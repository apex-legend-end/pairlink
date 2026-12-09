package app.pairlink.android

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Finds the Mac on the home network by the name it announces (Bonjour). */
object NsdFinder {
    private const val TYPE = "_pairlink._tcp."

    /** Returns the Mac's address and port, or null if it did not show up in time. */
    fun find(context: Context, timeoutMs: Long): Pair<String, Int>? {
        val manager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
        val latch = CountDownLatch(1)
        var result: Pair<String, Int>? = null
        var resolving = false

        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                resolving = false
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo?) {
                val address = serviceInfo?.host?.hostAddress
                // Only plain IPv4 addresses (like 192.168.1.20): the Mac's IPv6 addresses are not usable here.
                if (address != null && !address.contains(':') && serviceInfo.port > 0) {
                    result = Pair(address, serviceInfo.port)
                    latch.countDown()
                }
                resolving = false
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                latch.countDown()
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onDiscoveryStarted(serviceType: String?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo?) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                if (serviceInfo == null || resolving) return
                resolving = true
                try {
                    @Suppress("DEPRECATION")
                    manager.resolveService(serviceInfo, resolveListener)
                } catch (e: Exception) {
                    resolving = false
                }
            }
        }

        try {
            manager.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (e: Exception) {
            return null
        }
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            // fall through and clean up
        }
        try {
            manager.stopServiceDiscovery(discoveryListener)
        } catch (e: Exception) {
            // already stopped
        }
        return result
    }
}
