package org.xrealflash

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address

/**
 * The glasses expose two ethernet functions over USB (NCM -> usb1/169.254.1.1 and ECM ->
 * usb0/169.254.2.1). Android's EthernetTracker picks them up as `eth*` networks, and an app
 * can use such a network without root by taking its socket factory — no `ip rule`, no NAT,
 * which are only needed for a shell that starts with root.
 *
 * Both links can be present at once, and SSH (dropbear) lives on the NCM one. Picking "the
 * first ethernet network" is therefore a coin toss: a socket bound to the ECM link cannot
 * reach 169.254.1.1. So the links are returned together with the address that belongs to
 * each of them, NCM first.
 */
object Net {

    data class Link(val network: Network, val host: String)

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

    /** All (network, host) pairs to try, the configured host included. */
    fun targets(context: Context, preferred: String? = null): List<Pair<Network?, String>> {
        val out = ArrayList<Pair<Network?, String>>()
        if (preferred != null && preferred.isNotEmpty()) out += null to preferred
        for (link in links(context)) {
            out += link.network to link.host
            if (preferred != null && preferred.isNotEmpty() && preferred != link.host) {
                out += link.network to preferred
            }
        }
        if (out.isEmpty()) out += null to (preferred ?: Settings.DEFAULT_HOST)
        return out
    }
}
