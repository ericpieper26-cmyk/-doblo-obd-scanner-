package de.dobloobd.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import javax.net.SocketFactory
import kotlin.coroutines.resume

/**
 * Liefert die SocketFactory des aktuell verbundenen WLANs.
 *
 * Hintergrund: Das WLAN des OBD-Adapters hat kein Internet. Android routet Sockets dann
 * oft über Mobilfunk – die Verbindung zu 192.168.0.10 schlägt fehl. Durch Binden an das
 * WLAN-Netzwerk umgehen wir das, ohne mobile Daten abschalten zu müssen.
 */
class WifiNetworkFinder(context: Context) {

    private val cm = context.getSystemService(ConnectivityManager::class.java)

    /** Ohne WLAN abbrechen statt über Mobilfunk zu suchen – dort ist der Adapter nie erreichbar. */
    suspend fun wifiSocketFactory(timeoutMs: Long = 3_000): SocketFactory =
        findWifiNetwork(timeoutMs)?.socketFactory
            ?: throw IOException("Handy ist nicht im WLAN des Adapters")

    private suspend fun findWifiNetwork(timeoutMs: Long): Network? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runCatching { cm.unregisterNetworkCallback(this) }
                    if (cont.isActive) cont.resume(network)
                }
            }
            cm.registerNetworkCallback(request, callback)
            cont.invokeOnCancellation { runCatching { cm.unregisterNetworkCallback(callback) } }
        }
    }
}
