package app.netlify.ringiva.sip

import android.content.Context
import android.os.PowerManager
import android.util.Log

class SipWakeLockManager(context: Context) {
    private val TAG = "SipWakeLockManager"
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var incomingWakeLock: PowerManager.WakeLock? = null
    private var proximityWakeLock: PowerManager.WakeLock? = null

    init {
        try {
            cpuWakeLock = powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "Ringiva:CpuWakeLock"
            )?.apply { setReferenceCounted(false) }

            @Suppress("DEPRECATION")
            incomingWakeLock = powerManager?.newWakeLock(
                PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "Ringiva:IncomingCallWakeLock"
            )?.apply { setReferenceCounted(false) }

            if (powerManager != null && powerManager.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                proximityWakeLock = powerManager.newWakeLock(
                    PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                    "Ringiva:ProximityScreenOff"
                )?.apply { setReferenceCounted(false) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize wake locks: ${e.message}")
        }
    }

    fun acquireCpuWakeLock(timeoutMs: Long = 3600_000L) {
        try {
            if (cpuWakeLock?.isHeld == false) {
                cpuWakeLock?.acquire(timeoutMs)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error acquiring CPU wake lock: ${e.message}")
        }
    }

    fun releaseCpuWakeLock() {
        try {
            if (cpuWakeLock?.isHeld == true) {
                cpuWakeLock?.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing CPU wake lock: ${e.message}")
        }
    }

    fun acquireIncomingWakeLock(timeoutMs: Long = 30_000L) {
        try {
            if (incomingWakeLock?.isHeld == false) {
                incomingWakeLock?.acquire(timeoutMs)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error acquiring incoming wake lock: ${e.message}")
        }
    }

    fun releaseIncomingWakeLock() {
        try {
            if (incomingWakeLock?.isHeld == true) {
                incomingWakeLock?.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing incoming wake lock: ${e.message}")
        }
    }

    fun acquireProximityWakeLock() {
        try {
            if (proximityWakeLock?.isHeld == false) {
                proximityWakeLock?.acquire(10 * 60 * 1000L) // 10 minutes max
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error acquiring proximity wake lock: ${e.message}")
        }
    }

    fun releaseProximityWakeLock() {
        try {
            if (proximityWakeLock?.isHeld == true) {
                proximityWakeLock?.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing proximity wake lock: ${e.message}")
        }
    }

    fun releaseAll() {
        releaseCpuWakeLock()
        releaseIncomingWakeLock()
        releaseProximityWakeLock()
    }
}
