package com.example.telecom

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import com.example.DeveloperConfig
import com.example.service.VoipConnectionService

object TelecomManagerHelper {
    private const val ACCOUNT_ID = "VoiphonePhoneAccount"

    fun getPhoneAccountHandle(context: Context): PhoneAccountHandle {
        val componentName = ComponentName(context, VoipConnectionService::class.java)
        return PhoneAccountHandle(componentName, ACCOUNT_ID)
    }

    fun registerPhoneAccount(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                    ?: return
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
                    .setAddress(Uri.fromParts("voiphone", "Voiphone", null))
                    .setSubscriptionAddress(Uri.fromParts("voiphone", "Voiphone", null))
                    .setShortDescription("Voiphone SIP Calling")
                    .addSupportedUriScheme("voiphone")
                    .addSupportedUriScheme("sip")
                    .setExtras(extras)
                    .build()

                telecomManager.registerPhoneAccount(account)
            } catch (e: Exception) {
                android.util.Log.e("TelecomManagerHelper", "Failed to register phone account: ${e.message}")
            }
        }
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
                        putString("com.example.EXTRA_CALLER_NAME", name)
                        putInt("com.example.EXTRA_CALL_ID", callId)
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
