package app.netlify.ringiva.audio

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.Executors

class DtmfPlayer(context: Context) {
    private val executor = Executors.newSingleThreadExecutor()
    private var toneGenerator: ToneGenerator? = null
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vm?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    init {
        executor.execute {
            try {
                // STREAM_DTMF is specifically optimized for dialpad feedback without audio focus contention
                toneGenerator = ToneGenerator(AudioManager.STREAM_DTMF, 75)
            } catch (_: Exception) {}
        }
    }

    fun playTone(digit: Char, enableSound: Boolean = true, enableHaptic: Boolean = true) {
        executor.execute {
            if (enableHaptic && vibrator?.hasVibrator() == true) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator.vibrate(VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(20)
                    }
                } catch (_: Exception) {}
            }

            if (enableSound && toneGenerator != null) {
                val tone = when (digit) {
                    '1' -> ToneGenerator.TONE_DTMF_1
                    '2' -> ToneGenerator.TONE_DTMF_2
                    '3' -> ToneGenerator.TONE_DTMF_3
                    '4' -> ToneGenerator.TONE_DTMF_4
                    '5' -> ToneGenerator.TONE_DTMF_5
                    '6' -> ToneGenerator.TONE_DTMF_6
                    '7' -> ToneGenerator.TONE_DTMF_7
                    '8' -> ToneGenerator.TONE_DTMF_8
                    '9' -> ToneGenerator.TONE_DTMF_9
                    '0' -> ToneGenerator.TONE_DTMF_0
                    '*' -> ToneGenerator.TONE_DTMF_S
                    '#' -> ToneGenerator.TONE_DTMF_P
                    else -> ToneGenerator.TONE_PROP_BEEP
                }
                try {
                    toneGenerator?.startTone(tone, 80)
                } catch (_: Exception) {}
            }
        }
    }

    fun release() {
        executor.execute {
            try {
                toneGenerator?.release()
                toneGenerator = null
            } catch (_: Exception) {}
        }
        executor.shutdown()
    }
}

