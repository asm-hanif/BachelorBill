package android.net
import fake.Cloud
class Network
class NetworkCapabilities { fun hasCapability(c: Int) = true; companion object { const val NET_CAPABILITY_INTERNET = 12 } }
class ConnectivityManager(private val devId: String) {
    open class NetworkCallback { open fun onAvailable(network: Network) {}; open fun onLost(network: Network) {} }
    private val d get() = Cloud.dev(devId)
    val activeNetwork: Network? get() = if (d.online) Network() else null
    fun getNetworkCapabilities(n: Network): NetworkCapabilities? = NetworkCapabilities()
    fun registerDefaultNetworkCallback(cb: NetworkCallback) { synchronized(Cloud.lock) { d.net.add { on -> if (on) cb.onAvailable(Network()) else cb.onLost(Network()) } } }
    fun unregisterNetworkCallback(cb: NetworkCallback) { synchronized(Cloud.lock) { d.net.clear() } }
}
