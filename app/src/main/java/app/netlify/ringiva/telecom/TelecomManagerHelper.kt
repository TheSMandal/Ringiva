package app.netlify.ringiva.telecom

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import app.netlify.ringiva.DeveloperConfig
import app.netlify.ringiva.service.VoipConnectionService

object TelecomManagerHelper {
    private const val ACCOUNT_ID = "RingivaPhoneAccount"

    /** The real state of our self-managed phone account, so the UI can
     *  tell the user exactly what is wrong instead of one generic line:
     *  MISSING = never registered (or registration failed), DISABLED =
     *  registered but switched off in system Settings (only the user
     *  can switch it back on), FAILED = registration threw (reason
     *  carried), REGISTERED = present and enabled. */
    sealed interface PhoneAccountState {
        data object Registered : PhoneAccountState
        data object Missing : PhoneAccountState
        data object Disabled : PhoneAccountState
        data class Failed(val reason: String) : PhoneAccountState
    }

    fun getPhoneAccountState(context: Context): PhoneAccountState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return PhoneAccountState.Failed("Android version below 8.0")
        }
        return try {
            val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                ?: return PhoneAccountState.Failed("Telecom service unavailable")
            val account = telecomManager.getPhoneAccount(getPhoneAccountHandle(context))
            when {
                account == null -> PhoneAccountState.Missing
                !account.isEnabled -> PhoneAccountState.Disabled
                else -> PhoneAccountState.Registered
            }
        } catch (e: Exception) {
            PhoneAccountState.Failed(e.message ?: "Unknown error")
        }
    }

    fun getPhoneAccountHandle(context: Context): PhoneAccountHandle {
        val componentName = ComponentName(context, VoipConnectionService::class.java)
        return PhoneAccountHandle(componentName, ACCOUNT_ID)
    }

    /**
     * (Re-)register the self-managed phone account. Returns true when
     * the account is registered AND enabled afterwards, false otherwise
     * — the old version swallowed every failure silently (Log.e only),
     * so tapping Fix could do nothing and the error stayed. Callers
     * that need the reason should use [getPhoneAccountState] after.
     */
    fun registerPhoneAccount(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                    ?: return false
                val handle = getPhoneAccountHandle(context)

                try {
                    telecomManager.unregisterPhoneAccount(handle)
                } catch (_: Exception) {}

                val extras = Bundle().apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        @Suppress("DEPRECATION")
                        putBoolean(PhoneAccount.EXTRA_LOG_SELF_MANAGED_CALLS, false)
                    }
                    putBoolean("android.telecom.extra.SKIP_CALL_LOGGING", true)
                }

                @Suppress("DEPRECATION")
                val account = PhoneAccount.builder(handle, DeveloperConfig.APP_NAME)
                    .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                    .setAddress(Uri.fromParts("voiphone", "Ringiva", null))
                    .setSubscriptionAddress(Uri.fromParts("voiphone", "Ringiva", null))
                    .setShortDescription("Ringiva SIP Calling")
                    .addSupportedUriScheme("voiphone")
                    .addSupportedUriScheme("sip")
                    .setExtras(extras)
                    .build()

                telecomManager.registerPhoneAccount(account)
                // Re-check: registration can silently leave the account
                // disabled (user switched it off before), which a
                // re-register cannot fix — only the user can enable it.
                return getPhoneAccountState(context) == PhoneAccountState.Registered
            } catch (e: Exception) {
                android.util.Log.e("TelecomManagerHelper", "Failed to register phone account: ${e.message}")
                return false
            }
        }
        return false
    }

    fun isPhoneAccountRegistered(context: Context): Boolean {
        return getPhoneAccountState(context) == PhoneAccountState.Registered
    }

    fun reportIncomingCall(context: Context, number: String, name: String, callId: Int = -1) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return
                val handle = getPhoneAccountHandle(context)
                val cleanNumber = number.removePrefix("sip:")

                val extras = Bundle().apply {
                    putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, Uri.fromParts("voiphone", cleanNumber, null))
                    putBoolean("android.telecom.extra.SKIP_CALL_LOGGING", true)
                    val incomingExtras = Bundle().apply {
                        putString("app.netlify.ringiva.EXTRA_CALLER_NAME", name)
                        putInt("app.netlify.ringiva.EXTRA_CALL_ID", callId)
                        putBoolean("android.telecom.extra.SKIP_CALL_LOGGING", true)
                    }
                    putBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS, incomingExtras)
                }
                telecomManager.addNewIncomingCall(handle, extras)
            } catch (e: Exception) {
                android.util.Log.e("TelecomManagerHelper", "Error reporting incoming call to Telecom: ${e.message}")
            }
        }
    }
}
