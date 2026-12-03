package app.netlify.ringiva.sip

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class NetworkMonitoringManager private constructor(private val context: Context) {

    private val monitorScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _networkStatus = MutableStateFlow("Online")
    val networkStatus: StateFlow<String> = _networkStatus.asStateFlow()

    private val _isNetworkAvailable = MutableStateFlow(true)
    val isNetworkAvailable: StateFlow<Boolean> = _isNetworkAvailable.asStateFlow()

    private var lastTransportType: Int? = null
    private var lastIpAddress: String? = null

    companion object {
        private const val TAG = "RingivaNetworkMonitor"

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

    fun startMonitoring() {
        if (connectivityManager == null) return

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        try {
            connectivityManager.registerNetworkCallback(
                request,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        Log.d(TAG, "Network became available")
                        _isNetworkAvailable.value = true
                        updateStatus(network)
                        checkIpChange(network)
                        handleNetworkRecovery()
                    }

                    override fun onLost(network: Network) {
                        Log.d(TAG, "Network lost")
                        _isNetworkAvailable.value = false
                        _networkStatus.value = "Offline (Reconnecting...)"
                    }

                    override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                        // FIX (1.1.19): a same-network IP change (DHCP
                        // renew, router reboot) does not change
                        // capabilities, so checkIpChange was never reached
                        // for it — the SIP contact went stale while the
                        // badge still said "Registered". Link-properties
                        // changes catch exactly that case.
                        checkIpChange(network)
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        capabilities: NetworkCapabilities
                    ) {
                        val currentTransport = when {
                            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkCapabilities.TRANSPORT_WIFI
                            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkCapabilities.TRANSPORT_CELLULAR
                            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkCapabilities.TRANSPORT_ETHERNET
                            else -> -1
                        }

                        if (lastTransportType != null && lastTransportType != currentTransport && currentTransport != -1) {
                            Log.d(TAG, "Network interface transition detected: $lastTransportType -> $currentTransport")
                            handleNetworkInterfaceSwitch(network, currentTransport)
                        }
                        lastTransportType = currentTransport
                        updateStatus(network)
                        checkIpChange(network)
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register network callback", e)
        }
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

    private fun handleNetworkInterfaceSwitch(network: Network, newTransport: Int) {
        monitorScope.launch {
            // Full engine rebuild on network switch (Wi-Fi <-> Cellular):
            // a bare re-REGISTER is not enough — the transports stay bound
            // to the old interface/IP. SipEngine.reconnectOnNetworkChange
            // removes the accounts, recreates the transports and re-adds
            // the accounts (or, when a call is active, does the lighter
            // re-register + media repair instead of tearing down accounts
            // under a live call).
            Log.i(TAG, "Triggering full SIP engine rebuild due to network switch")
            SipEngine.getInstance(context).reconnectOnNetworkChange(network)
        }
    }

    /**
     * Detects a local IP address change on the active network (e.g. the
     * Wi-Fi router gave a new address, or the interface switched). A new
     * IP means the SIP contact is stale and an in-progress call's audio
     * path may be broken — SipEngine.handleIpChange re-registers and
     * re-establishes the media bridge for active calls.
     */
    private fun checkIpChange(network: Network) {
        val current = currentIpAddress(network) ?: return
        val last = lastIpAddress
        lastIpAddress = current
        if (last != null && last != current) {
            Log.i(TAG, "Local IP changed: $last -> $current; re-establishing SIP + call audio")
            monitorScope.launch {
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

    private fun handleNetworkRecovery() {
        monitorScope.launch {
            Log.i(TAG, "Network restored: re-verifying SIP registration")
            SipEngine.getInstance(context).reRegisterAllAccounts()
        }
    }
}
