package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

class RingtonePlayer(private val context: Context) {
    private var ringtone: Ringtone? = null
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vm?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    fun startRinging(
        customUriStr: String? = null,
        vibratePattern: String = "Medium",
        withVibration: Boolean = true
    ) {
        stopRinging()
        try {
            val uri = if (!customUriStr.isNullOrBlank()) {
                Uri.parse(customUriStr)
            } else {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            }

            ringtone = RingtoneManager.getRingtone(context, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                ringtone?.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            }
            ringtone?.play()
        } catch (_: Exception) {}

        if (withVibration) startVibration(vibratePattern)
    }

    /** Vibration only, no sound — used when the user picked Silent, and
     *  never plays a ringtone by accident. */
    fun startVibrationOnly(vibratePattern: String = "Medium") {
        stopRinging()
        startVibration(vibratePattern)
    }

    private fun startVibration(pattern: String) {
        if (vibrator?.hasVibrator() != true) return
        val patternArray = when (pattern) {
            "Short" -> longArrayOf(0, 300, 200, 300, 1000)
            "Long" -> longArrayOf(0, 1000, 500, 1000, 1000)
            "Pulse" -> longArrayOf(0, 150, 100, 150, 100, 150, 800)
            else -> longArrayOf(0, 500, 300, 500, 1000) // Medium
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(patternArray, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(patternArray, 0)
            }
        } catch (_: Exception) {}
    }

    fun stopRinging() {
        try {
            ringtone?.stop()
            ringtone = null
        } catch (_: Exception) {}

        try {
            vibrator?.cancel()
        } catch (_: Exception) {}
    }
}
