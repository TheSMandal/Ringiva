package app.netlify.ringiva.sip

import android.content.Context
import android.util.Log
import app.netlify.ringiva.data.RingivaDatabase
import app.netlify.ringiva.data.entity.CallRecordingEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.pjsip.pjsua2.AudioMedia
import org.pjsip.pjsua2.AudioMediaRecorder
import org.pjsip.pjsua2.pjmedia_type
import org.pjsip.pjsua2.pjsua_call_media_status
import java.io.File
import java.util.UUID

object RecordingManager {
    private const val TAG = "RecordingManager"
    private var currentRecorder: AudioMediaRecorder? = null
    private var currentRecordingFile: File? = null
    private var recordingStartTimeMs: Long = 0L
    private var recordingCallId: String = ""
    private var recordingRemoteNumber: String = ""
    private var recordingRemoteName: String = ""
    private var recordingDirection: String = "Unknown"
    private var recordingAccount: String = "Unknown"
    // The call audio currently feeding the recorder (kept so stop can
    // disconnect it before the recorder is deleted). FIX (1.1.25,
    // R-03): identity is tracked by conference portId, not wrapper
    // object — a bridge rebuild hands back a NEW AudioMedia wrapper
    // for the same port, and the old === check missed it, attaching
    // the same port twice (double level) and detaching incompletely.
    private var attachedCallAudio: AudioMedia? = null
    private var attachedCaptureMedia: AudioMedia? = null
    private var attachedCallPortId: Int = -1
    private var attachedCapturePortId: Int = -1
    // Whether the capture (mic) side is currently feeding the
    // recorder. Gated on !isMuted && !isOnHold (R-03): speech the
    // user believes is muted/held must never reach the WAV.
    private var captureFeeding: Boolean = false

    private fun captureShouldFeed(): Boolean {
        val session = SipEngine.activeCall.value
        return RecordingGatePolicy.feedCapture(
            isMuted = session?.isMuted == true,
            isOnHold = session?.isOnHold == true
        )
    }

    fun isRecordingActive(): Boolean = currentRecorder != null

    /** Elapsed recording time in milliseconds, or 0 when no recording is active. */
    fun recordingElapsedMs(): Long = synchronized(this) {
        if (currentRecorder == null || recordingStartTimeMs <= 0L) 0L
        else (System.currentTimeMillis() - recordingStartTimeMs).coerceAtLeast(0L)
    }

    /**
     * Connects live call audio to the recorder. Call this when the
     * media bridge is (re)built AND when recording starts mid-call.
     * Both directions are recorded: the remote side (call audio) and
     * the local microphone (capture device) both transmit into the
     * recorder, so the WAV holds the whole conversation, not one side.
     *
     * This is the fix for "recording does not work": startRecording
     * only created the file — NOTHING ever transmitted audio into it,
     * so every recording was silent (a header-only WAV). Idempotent:
     * attaching the same pair twice is a no-op.
     */
    fun attachCallAudio(callAudio: AudioMedia, captureMedia: AudioMedia) {
        synchronized(this) {
            val recorder = currentRecorder ?: return
            val callPortId = try { callAudio.portId } catch (_: Throwable) { -1 }
            val capturePortId = try { captureMedia.portId } catch (_: Throwable) { -1 }
            val feedCapture = captureShouldFeed()
            if (attachedCallPortId == callPortId && callPortId >= 0 &&
                attachedCapturePortId == capturePortId && capturePortId >= 0
            ) {
                // Same ports already attached: only the mute/hold
                // gate may have changed.
                refreshCaptureGateLocked(recorder, feedCapture)
                return
            }
            try {
                // Detach the old pair before attaching the new one, so
                // a rebuilt bridge never double-feeds the recorder.
                detachCallAudioLocked(recorder)
                callAudio.startTransmit(recorder)
                if (feedCapture) captureMedia.startTransmit(recorder)
                attachedCallAudio = callAudio
                attachedCaptureMedia = captureMedia
                attachedCallPortId = callPortId
                attachedCapturePortId = capturePortId
                captureFeeding = feedCapture
                Log.i(TAG, "Recorder attached to call audio (captureFeeding=$feedCapture)")
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to attach recorder to call audio: ${e.message}", e)
            }
        }
    }

    /**
     * Re-apply the mute/hold capture gate after a mute or hold change
     * (R-03). Must run on the PJSIP thread (start/stopTransmit).
     * No-op when not recording or nothing is attached yet — the next
     * attach applies the gate from the session state.
     */
    fun refreshCaptureGate() {
        synchronized(this) {
            val recorder = currentRecorder ?: return
            refreshCaptureGateLocked(recorder, captureShouldFeed())
        }
    }

    private fun refreshCaptureGateLocked(recorder: AudioMediaRecorder, feedCapture: Boolean) {
        val capture = attachedCaptureMedia ?: return
        if (feedCapture == captureFeeding) return
        try {
            if (feedCapture) capture.startTransmit(recorder)
            else capture.stopTransmit(recorder)
            captureFeeding = feedCapture
            Log.i(TAG, "Recorder capture gate: feeding=$feedCapture")
        } catch (e: Throwable) {
            Log.e(TAG, "Recorder capture gate failed: ${e.message}", e)
        }
    }

    /** Disconnects the call audio from the recorder (before it is deleted). */
    fun detachCallAudio() {
        synchronized(this) {
            val recorder = currentRecorder ?: return
            detachCallAudioLocked(recorder)
        }
    }

    private fun detachCallAudioLocked(recorder: AudioMediaRecorder) {
        try { attachedCallAudio?.stopTransmit(recorder) } catch (_: Throwable) {}
        if (captureFeeding) {
            try { attachedCaptureMedia?.stopTransmit(recorder) } catch (_: Throwable) {}
        }
        attachedCallAudio = null
        attachedCaptureMedia = null
        attachedCallPortId = -1
        attachedCapturePortId = -1
        captureFeeding = false
    }

    /**
     * Attaches the recorder to the CURRENT active call — used when the
     * user taps Record mid-call, after the media bridge was already
     * built (onCallMediaState will not fire again). Must run on the
     * PJSIP thread: it reads call media. No-op when there is no active
     * call or no media yet (the media-state hook attaches then).
     */
    fun attachToActiveCall() {
        val session = SipEngine.activeCall.value ?: return
        val callIdInt = session.callId.toIntOrNull() ?: return
        val call = SipEngine.callMap[callIdInt] ?: return
        val endpoint = SipEngine.endpoint ?: return
        try {
            val ci = call.info
            for (i in 0 until ci.media.size.toInt()) {
                val mi = ci.media.get(i)
                if (mi.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                    mi.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                    // Null-safe typecast (FIX 1.1.23): skip this stream
                    // instead of aborting the attach.
                    val callAudio = AudioMedia.typecastFromMedia(call.getMedia(mi.index.toLong()))
                        ?: continue
                    val capture = endpoint.audDevManager()?.captureDevMedia ?: return
                    attachCallAudio(callAudio, capture)
                    return
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "attachToActiveCall failed: ${e.message}", e)
        }
    }

    fun startRecording(
        context: Context,
        callId: String,
        remoteNumber: String,
        remoteName: String
    ): AudioMediaRecorder? {
        synchronized(this) {
            if (currentRecorder != null) {
                Log.w(TAG, "Recording already in progress for call $recordingCallId")
                return currentRecorder
            }

            var recorder: AudioMediaRecorder? = null
            try {
                val dir = File(context.getExternalFilesDir(null), "RingivaRecordings").apply {
                    if (!exists()) mkdirs()
                }
                val filename = "Ringiva_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.wav"
                val file = File(dir, filename)

                recorder = AudioMediaRecorder()
                recorder.createRecorder(file.absolutePath)

                currentRecorder = recorder
                currentRecordingFile = file
                recordingStartTimeMs = System.currentTimeMillis()
                recordingCallId = callId
                recordingRemoteNumber = remoteNumber
                recordingRemoteName = remoteName
                // FIX (1.1.25, m-08): real direction/account from the
                // live session, never invented "Call"/"Ringiva SIP".
                val session = SipEngine.activeCall.value
                recordingDirection = when (session?.isIncoming) {
                    true -> "Incoming"
                    false -> "Outgoing"
                    null -> "Unknown"
                }
                recordingAccount = session?.accountName?.ifBlank { "Unknown" } ?: "Unknown"

                Log.i(TAG, "Started PJSIP audio recording to ${file.absolutePath}")
                return recorder
            } catch (e: Throwable) {
                // FIX (1.1.15): delete a half-created native recorder so
                // a failed createRecorder never leaves a native object
                // for the GC finalizer on an unregistered thread (which
                // trips the same pjlib thread-registration assertion).
                try { recorder?.delete() } catch (_: Throwable) {}
                Log.e(TAG, "Failed to start audio recording: ${e.message}", e)
                return null
            }
        }
    }

    fun stopRecording(context: Context) {
        synchronized(this) {
            val recorder = currentRecorder ?: return
            val file = currentRecordingFile
            val startTime = recordingStartTimeMs
            val durationSec = if (startTime > 0) ((System.currentTimeMillis() - startTime) / 1000).toInt() else 0

            try {
                // Disconnect the call audio first, then delete the
                // recorder: deleting while still connected can cut the
                // WAV header short.
                detachCallAudio()
                // AudioMediaRecorder deletion in pjsua2 closes the WAV header and finishes the file
                recorder.delete()
                Log.i(TAG, "PJSIP Audio recorder deleted and finalized")
            } catch (e: Throwable) {
                Log.e(TAG, "Error stopping recorder: ${e.message}", e)
            } finally {
                currentRecorder = null
                currentRecordingFile = null
                recordingStartTimeMs = 0L
            }

            if (file != null && file.exists() && file.length() > 0) {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val db = RingivaDatabase.getInstance(context)
                        // Sweep (Fix 4): never store a raw SIP URI as
                        // the caller name — a URI or a duplicate of the
                        // number becomes the formatted +91 number.
                        val cleanName = app.netlify.ringiva.data.SipUriUtils.historyStoreName(
                            recordingRemoteName, recordingRemoteNumber, null
                        )
                        val entity = CallRecordingEntity(
                            callerName = cleanName.ifBlank { recordingRemoteNumber },
                            callerNumber = recordingRemoteNumber,
                            filePath = file.absolutePath,
                            durationMs = (System.currentTimeMillis() - startTime).coerceAtLeast(0L),
                            timestamp = startTime,
                            direction = recordingDirection,
                            sipAccount = recordingAccount,
                            fileSize = file.length()
                        )
                        db.callRecordingDao().insertRecording(entity)
                        Log.i(TAG, "Saved recording record to database: ${file.name} ($durationSec s)")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to insert recording entity: ${e.message}", e)
                    }
                }
            }
        }
    }
}
