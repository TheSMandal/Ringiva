package app.netlify.ringiva.sip

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Watches the DEFAULT network only (FIX 1.1.25, R-05).
 *
 * The old monitor registered for every INTERNET network: with Wi-Fi
 * and mobile both up, capabilities flipped per network, onLost for
 * one network declared Offline while the other was still up, IP
 * comparisons crossed networks, and startMonitoring() stacked a new
 * callback on every call (app start + boot receiver) — rebuild
 * storms that could delete accounts under a ringing INVITE.
 *
 * Now: one default-network callback, idempotent start, and every
 * engine action debounced/coalesced so a flapping interface produces
 * one rebuild for the settled state, not one per flap. The engine
 * additionally guards ringing calls (reconnectOnNetworkChange).
 */
class NetworkMonitoringManager private constructor(private val context: Context) {

    private val monitorScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _networkStatus = MutableStateFlow("Online")
    val networkStatus: StateFlow<String> = _networkStatus.asStateFlow()

    private val _isNetworkAvailable = MutableStateFlow(true)
    val isNetworkAvailable: StateFlow<Boolean> = _isNetworkAvailable.asStateFlow()

    private val monitoringStarted = AtomicBoolean(false)

    // Settled-state snapshot of the default network. Actions compare
    // against this, never against another network's values.
    @Volatile private var defaultNetwork: Network? = null
    @Volatile private var lastTransportType: Int? = null
    @Volatile private var lastIpAddress: String? = null
    @Volatile private var wasOffline: Boolean = false

    private var pendingActionJob: Job? = null
    private val actionLock = Any()

    companion object {
        private const val TAG = "RingivaNetworkMonitor"

        /** Coalescing window: interface flaps inside it produce one
         *  engine action for the final settled state. */
        private const val DEBOUNCE_MS = 1500L

        @Volatile
        private var INSTANCE: NetworkMonitoringManager? = null

        fun getInstance(context: Context): NetworkMonitoringManager {
            return INSTANCE ?: synchronized(this) {
                val instance = NetworkMonitoringManager(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }
    }

    /** Idempotent: repeated calls register exactly one callback. */
    fun startMonitoring() {
        val cm = connectivityManager ?: return
        if (!monitoringStarted.compareAndSet(false, true)) {
            Log.d(TAG, "startMonitoring: already monitoring, ignoring")
            return
        }
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Log.d(TAG, "Default network available: $network")
                    _isNetworkAvailable.value = true
                    val previous = defaultNetwork
                    defaultNetwork = network
                    updateStatus(network)
                    val recoveredFromOffline = wasOffline
                    wasOffline = false
                    when {
                        previous != null && previous != network ->
                            scheduleInterfaceSwitch(network)
                        recoveredFromOffline ->
                            scheduleRecovery()
                        else -> checkIpChange(network)
                    }
                }

                override fun onLost(network: Network) {
                    // Only the default network's loss is Offline. If
                    // another network becomes default, onAvailable
                    // follows immediately and recovery is scheduled
                    // from there — no rebuild for the gap itself.
                    if (network != defaultNetwork) return
                    Log.d(TAG, "Default network lost: $network")
                    defaultNetwork = null
                    lastTransportType = null
                    lastIpAddress = null
                    wasOffline = true
                    _isNetworkAvailable.value = false
                    _networkStatus.value = "Offline (Reconnecting...)"
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    if (network != defaultNetwork) return
                    // Same-network IP change (DHCP renew, router
                    // reboot): capabilities do not change, so this is
                    // the only signal the SIP contact went stale.
                    checkIpChange(network)
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities
                ) {
                    if (network != defaultNetwork) return
                    val currentTransport = transportOf(capabilities)
                    val previousTransport = lastTransportType
                    lastTransportType = currentTransport
                    updateStatus(network)
                    if (previousTransport != null && currentTransport != -1 &&
                        previousTransport != currentTransport
                    ) {
                        Log.d(
                            TAG,
                            "Default network transport transition: " +
                                "$previousTransport -> $currentTransport"
                        )
                        scheduleInterfaceSwitch(network)
                    } else {
                        checkIpChange(network)
                    }
                }
            })
            Log.i(TAG, "Default-network monitoring started")
        } catch (e: Exception) {
            monitoringStarted.set(false)
            Log.e(TAG, "Failed to register default network callback", e)
        }
    }

    private fun transportOf(capabilities: NetworkCapabilities): Int = when {
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
            NetworkCapabilities.TRANSPORT_WIFI
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
            NetworkCapabilities.TRANSPORT_CELLULAR
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
            NetworkCapabilities.TRANSPORT_ETHERNET
        else -> -1
    }

    private fun updateStatus(network: Network) {
        val caps = connectivityManager?.getNetworkCapabilities(network) ?: return
        val status = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Online (Wi-Fi)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Online (Mobile Data)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Online (Ethernet)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "Online (VPN)"
            else -> "Online"
        }
        _networkStatus.value = status
    }

    /**
     * Debounce/coalesce: a newer scheduled action replaces a pending
     * one, and the action runs only if the network it was scheduled
     * for is still the default when the window expires.
     */
    private fun scheduleDebounced(network: Network?, action: () -> Unit) {
        synchronized(actionLock) {
            pendingActionJob?.cancel()
            pendingActionJob = monitorScope.launch {
                delay(DEBOUNCE_MS)
                if (network != null && network != defaultNetwork) {
                    Log.d(TAG, "Debounced action dropped: $network no longer default")
                    return@launch
                }
                action()
            }
        }
    }

    private fun scheduleInterfaceSwitch(network: Network) {
        scheduleDebounced(network) {
            // Full engine rebuild on interface switch (Wi-Fi <->
            // cellular): transports stay bound to the old interface,
            // so a bare re-REGISTER is not enough. The engine guards
            // live AND ringing calls (lighter repair instead of
            // tearing down accounts under a call).
            Log.i(TAG, "Triggering SIP engine rebuild for settled network switch")
            SipEngine.getInstance(context).reconnectOnNetworkChange(network)
        }
    }

    private fun scheduleRecovery() {
        scheduleDebounced(defaultNetwork) {
            Log.i(TAG, "Network restored: re-verifying SIP registration")
            SipEngine.getInstance(context).reRegisterAllAccounts()
        }
    }

    /**
     * Detects a local IP change on the default network. A new IP
     * means the SIP contact is stale and an in-progress call's audio
     * path may be broken — SipEngine.handleIpChange re-registers,
     * re-INVITEs a live call (R-06) and re-establishes the bridge.
     */
    private fun checkIpChange(network: Network) {
        val current = currentIpAddress(network) ?: return
        val last = lastIpAddress
        lastIpAddress = current
        if (last != null && last != current) {
            Log.i(TAG, "Local IP changed: $last -> $current; re-establishing SIP + call audio")
            scheduleDebounced(network) {
                SipEngine.getInstance(context).handleIpChange()
            }
        }
    }

    private fun currentIpAddress(network: Network): String? {
        // getLinkProperties(Network) needs API 29+ (minSdk is 24).
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val props = connectivityManager?.getLinkProperties(network) ?: return null
            props.linkAddresses
                .firstOrNull { it.address is java.net.Inet4Address }?.address?.hostAddress
                ?: props.linkAddresses.firstOrNull()?.address?.hostAddress
        } catch (_: Throwable) {
            null
        }
    }
}
