package org.xrealflash

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/**
 * The glasses expose two ethernet functions over USB (NCM -> usb1/169.254.1.1 and ECM ->
 * usb0/169.254.2.1). Android's EthernetTracker picks them up as `eth*` networks, and an app
 * can use such a network without root by taking its socket factory — no `ip rule`, no NAT,
 * which are only needed for a shell that starts with root.
 */
object Net {

    fun ethernet(context: Context): Network? {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return manager.allNetworks.firstOrNull { network ->
            manager.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        }
    }

    fun hasEthernet(context: Context): Boolean = ethernet(context) != null
}
