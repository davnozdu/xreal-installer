package org.xrealflash

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Where the glasses' sshd can be reached from the phone.
 *
 * The glasses expose two ethernet functions over USB (NCM -> usb1/169.254.1.1 and ECM ->
 * usb0/169.254.2.1). Android's EthernetTracker picks them up as `eth*` networks, and an app
 * can use such a network without root by taking its socket factory — no `ip rule`, no NAT,
 * which are only needed for a shell that starts with root.
 *
 * Both links can be present at once, and each [Network] routes only its own subnet, so a host
 * has to travel together with the link it belongs to. A host paired with the wrong link fails
 * with ENETUNREACH — and because that pair used to be tried last, its error was the only one
 * the user ever saw ("ошибка подключения") while the honest attempts stayed invisible.
 *
 * The custom USB tunnel (xbulk + the phone module / XREAL Stream) exports the glasses' sshd on
 * the phone's loopback, 127.0.0.1:8022. That path uses no ethernet network at all, so it is
 * tried as well — it is the one that works when Android or the launcher leaves the USB network
 * unusable.
 */
object Net {

    const val TUNNEL_HOST = "127.0.0.1"
    const val TUNNEL_PORT = 8022

    data class Link(val network: Network, val host: String)

    /** One way to reach the glasses: a network to bind to, an address and a port. */
    data class Target(val network: Network?, val host: String, val port: Int, val label: String)

    fun ethernet(context: Context): Network? = links(context).firstOrNull()?.network

    fun hasEthernet(context: Context): Boolean = links(context).isNotEmpty()

    fun links(context: Context): List<Link> {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val found = ArrayList<Link>()
        for (network in manager.allNetworks) {
            val capabilities = manager.getNetworkCapabilities(network) ?: continue
            if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            val host = manager.getLinkProperties(network)?.linkAddresses
                ?.mapNotNull { address ->
                    val ip = (address.address as? Inet4Address)?.hostAddress ?: return@mapNotNull null
                    when {
                        ip.startsWith("169.254.1.") -> "169.254.1.1"
                        ip.startsWith("169.254.2.") -> "169.254.2.1"
                        else -> null
                    }
                }
                ?.firstOrNull()
                ?: Settings.DEFAULT_HOST
            found += Link(network, host)
        }
        // NCM (169.254.1.0/24) carries the SSH daemon; try it before the ECM link.
        return found.sortedBy { if (it.host == Settings.DEFAULT_HOST) 0 else 1 }
    }

    /** True when the phone-side tunnel exposes the glasses' sshd on loopback. */
    fun tunnelOpen(timeoutMs: Int = 400): Boolean = BlockingProbe.ask(TUNNEL_HOST, TUNNEL_PORT, timeoutMs)

    /** Every way to reach the glasses, best first; a host is only ever paired with its link. */
    fun targets(context: Context, preferred: String? = null, port: Int = 22): List<Target> {
        val out = ArrayList<Target>()
        for (link in links(context)) {
            out += Target(link.network, link.host, port, "USB ${link.host}")
        }
        if (tunnelOpen()) out += Target(null, TUNNEL_HOST, TUNNEL_PORT, "туннель")
        // A custom address from the SSH settings is tried last: nothing is known about how the
        // phone should route it, and on this device an unbound socket only sees the internet.
        if (!preferred.isNullOrBlank() && out.none { it.host == preferred }) {
            out += Target(null, preferred, port, "обычная сеть $preferred")
        }
        if (out.isEmpty()) out += Target(null, preferred ?: Settings.DEFAULT_HOST, port, "обычная сеть")
        return out
    }

    /** A short connect test that must not run on the UI thread and must not wait long. */
    private object BlockingProbe {
        private val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "xreal-probe").apply { isDaemon = true }
        }

        fun ask(host: String, port: Int, timeoutMs: Int): Boolean {
            val future = executor.submit<Boolean> {
                runCatching {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(host, port), timeoutMs)
                        true
                    }
                }.getOrDefault(false)
            }
            return runCatching { future.get(timeoutMs.toLong() + 250, TimeUnit.MILLISECONDS) }
                .getOrDefault(false)
        }
    }
}
