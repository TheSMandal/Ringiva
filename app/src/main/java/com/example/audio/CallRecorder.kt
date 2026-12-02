package com.example.audio

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.example.data.entity.CallRecordingEntity
import kotlinx.coroutines.*
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

class CallRecorder(private val context: Context) {

    private val recorderScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var recordJob: Job? = null
    private var isRecordingActive = false
    private var currentRecordingFile: File? = null
    private var startTimestamp = 0L

    companion object {
        private const val TAG = "VoiphoneCallRecorder"
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
    }

    fun startRecording(callerName: String, callerNumber: String, isIncoming: Boolean): Boolean {
        Log.i(TAG, "Call recording is disabled to prevent Google Calling / Android Telecom conflicts")
        return false
    }

    fun stopRecording(
        callerName: String,
        callerNumber: String,
        isIncoming: Boolean,
        sipAccount: String
    ): CallRecordingEntity? {
        if (!isRecordingActive && currentRecordingFile == null) return null
        isRecordingActive = false
        recordJob?.cancel()

        val file = currentRecordingFile ?: return null
        val durationMs = System.currentTimeMillis() - startTimestamp
        val entity = CallRecordingEntity(
            callerName = callerName,
            callerNumber = callerNumber,
            filePath = file.absolutePath,
            durationMs = maxOf(durationMs, 1000L),
            timestamp = startTimestamp,
            direction = if (isIncoming) "Incoming" else "Outgoing",
            sipAccount = sipAccount,
            fileSize = file.length()
        )
        currentRecordingFile = null
        return entity
    }

    private fun writeWavHeader(
        out: FileOutputStream,
        totalAudioLen: Long,
        totalDataLen: Long,
        sampleRate: Int,
        channels: Int,
        byteRate: Int
    ) {
        val header = ByteArray(44)
        val bitRate = sampleRate * channels * 16 / 8

        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        header[16] = 16
        header[17] = 0
        header[18] = 0
        header[19] = 0
        header[20] = 1 // PCM
        header[21] = 0
        header[22] = channels.toByte()
        header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (bitRate and 0xff).toByte()
        header[29] = ((bitRate shr 8) and 0xff).toByte()
        header[30] = ((bitRate shr 16) and 0xff).toByte()
        header[31] = ((bitRate shr 24) and 0xff).toByte()
        header[32] = (channels * 16 / 8).toByte()
        header[33] = 0
        header[34] = 16
        header[35] = 0
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()

        out.write(header, 0, 44)
    }

    private fun updateWavHeader(wavFile: File, totalAudioLen: Long) {
        try {
            val raf = RandomAccessFile(wavFile, "rw")
            val totalDataLen = totalAudioLen + 36
            raf.seek(4)
            raf.write(
                byteArrayOf(
                    (totalDataLen and 0xff).toByte(),
                    ((totalDataLen shr 8) and 0xff).toByte(),
                    ((totalDataLen shr 16) and 0xff).toByte(),
                    ((totalDataLen shr 24) and 0xff).toByte()
                )
            )
            raf.seek(40)
            raf.write(
                byteArrayOf(
                    (totalAudioLen and 0xff).toByte(),
                    ((totalAudioLen shr 8) and 0xff).toByte(),
                    ((totalAudioLen shr 16) and 0xff).toByte(),
                    ((totalAudioLen shr 24) and 0xff).toByte()
                )
            )
            raf.close()
        } catch (_: Exception) {}
    }
}
