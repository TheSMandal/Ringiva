package app.netlify.ringiva.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/**
 * Plays the user's chosen ringtone (built-in, phone default, custom
 * file) with MediaPlayer, looping until stopped — like a phone's
 * ringtone. v1.1.9 used RingtoneManager.getRingtone().play() with ALL
 * exceptions silently swallowed, so a preview tap that played nothing
 * gave the user no clue why. This version returns the reason playback
 * did not start, so the Settings preview can tell the user (toast)
 * and the incoming-call path can fall back to the phone default.
 * Nothing here ever throws.
 */
class RingtonePlayer(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vm?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    /** Why playback did not start (null = playing). */
    enum class PlayError {
        /** No URI to play (no phone default set, or a blank custom URI). */
        NO_URI,
        /** Ring stream volume is 0 — raise the ring volume. */
        VOLUME_MUTED,
        /** Phone is in silent mode — nothing on the ring stream sounds. */
        SILENT_MODE,
        /** MediaPlayer could not open/decode the file. */
        PLAYBACK_FAILED
    }

    /**
     * Play [customUriStr] (or the phone default when null) on the
     * ringtone stream, looping. Returns null on success, otherwise
     * the reason nothing is heard. Callers: the Settings preview
     * toasts the reason; the incoming-call path falls back to the
     * phone default on PLAYBACK_FAILED / NO_URI only (VOLUME_MUTED
     * and SILENT_MODE mean the phone itself is silent — the default
     * would be silent too).
     */
    fun startRinging(
        customUriStr: String? = null,
        vibratePattern: String = "Medium",
        withVibration: Boolean = true
    ): PlayError? {
        stopRinging()
        val uri: Uri = if (!customUriStr.isNullOrBlank()) {
            runCatching { Uri.parse(customUriStr) }.getOrNull()
        } else {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        } ?: return PlayError.NO_URI

        // The on-device cause the VM cannot check: a silent phone or
        // a zero ring volume means MediaPlayer would "play" silently.
        // Say so instead of starting a silent player.
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audioManager?.ringerMode == AudioManager.RINGER_MODE_SILENT) {
            return PlayError.SILENT_MODE
        }
        if (audioManager?.getStreamVolume(AudioManager.STREAM_RING) == 0) {
            return PlayError.VOLUME_MUTED
        }

        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            player.setDataSource(context, uri)
            player.isLooping = true
            player.prepare()
            player.start()
            mediaPlayer = player
            if (withVibration) startVibration(vibratePattern)
            null
        } catch (e: Exception) {
            Log.w(TAG, "Ringtone playback failed for $uri", e)
            try {
                player.release()
            } catch (_: Exception) {
            }
            PlayError.PLAYBACK_FAILED
        }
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
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null

        try {
            vibrator?.cancel()
        } catch (_: Exception) {}
    }

    companion object {
        private const val TAG = "RingtonePlayer"
    }
}
