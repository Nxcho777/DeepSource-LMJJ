package cl.duoc.deepsource.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

internal fun validatedNetwork(context: Context) = callbackFlow {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    if (manager == null) {
        close()
        return@callbackFlow
    }

    fun publish(capabilities: NetworkCapabilities?) {
        trySend(capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
    }

    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = publish(networkCapabilities)
        override fun onLost(network: Network) = publish(null)
    }
    try {
        manager.registerDefaultNetworkCallback(callback)
        publish(manager.getNetworkCapabilities(manager.activeNetwork))
    } catch (_: SecurityException) {
        close()
        return@callbackFlow
    }
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
