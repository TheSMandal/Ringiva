package com.example.sip

import android.content.Context
import android.util.Log
import com.example.data.VoiphoneDatabase
import com.example.data.entity.CallRecordingEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.pjsip.pjsua2.AudioMediaRecorder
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

    fun isRecordingActive(): Boolean = currentRecorder != null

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

            try {
                val dir = File(context.getExternalFilesDir(null), "VoiphoneRecordings").apply {
                    if (!exists()) mkdirs()
                }
                val filename = "Voiphone_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.wav"
                val file = File(dir, filename)

                val recorder = AudioMediaRecorder()
                recorder.createRecorder(file.absolutePath)

                currentRecorder = recorder
                currentRecordingFile = file
                recordingStartTimeMs = System.currentTimeMillis()
                recordingCallId = callId
                recordingRemoteNumber = remoteNumber
                recordingRemoteName = remoteName

                Log.i(TAG, "Started PJSIP audio recording to ${file.absolutePath}")
                return recorder
            } catch (e: Throwable) {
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
                        val db = VoiphoneDatabase.getInstance(context)
                        val entity = CallRecordingEntity(
                            callerName = recordingRemoteName.ifBlank { recordingRemoteNumber },
                            callerNumber = recordingRemoteNumber,
                            filePath = file.absolutePath,
                            durationMs = (System.currentTimeMillis() - startTime).coerceAtLeast(0L),
                            timestamp = startTime,
                            direction = "Call",
                            sipAccount = "Voiphone SIP",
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
