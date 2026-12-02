package com.example.sip

import android.content.Context
import android.net.ConnectivityManager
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

    companion object {
        private const val TAG = "VoiphoneNetworkMonitor"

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
                        handleNetworkRecovery()
                    }

                    override fun onLost(network: Network) {
                        Log.d(TAG, "Network lost")
                        _isNetworkAvailable.value = false
                        _networkStatus.value = "Offline (Reconnecting...)"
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
                            handleNetworkInterfaceSwitch(currentTransport)
                        }
                        lastTransportType = currentTransport
                        updateStatus(network)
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

    private fun handleNetworkInterfaceSwitch(newTransport: Int) {
        monitorScope.launch {
            // Re-establish SIP registration immediately on network switch (Wi-Fi <-> Cellular)
            Log.i(TAG, "Triggering automatic SIP re-registration due to network switch")
            SipEngine.getInstance(context).reRegisterAllAccounts()
        }
    }

    private fun handleNetworkRecovery() {
        monitorScope.launch {
            Log.i(TAG, "Network restored: re-verifying SIP registration")
            SipEngine.getInstance(context).reRegisterAllAccounts()
        }
    }
}
