package eu.kanade.tachiyomi.novelplugin

import okhttp3.HttpUrl
import okhttp3.Interceptor
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Network guard for repositories and JavaScript plugins.
 *
 * Blocks loopback/LAN/link-local targets both as literals and as resolved DNS addresses, and runs
 * as a network interceptor so every redirect hop is checked again. This is not full egress
 * filtering: a plugin still fetches public hosts, but it cannot probe the user's local network.
 */
internal object NovelNetworkPolicy {

    fun networkInterceptor(): Interceptor = Interceptor { chain ->
        val request = chain.request()
        requireAllowedHost(request.url)
        chain.proceed(request)
    }

    /** Throws [IOException] when [url] points at a local or private address. */
    fun requireAllowedHost(url: HttpUrl) {
        if (isPrivateHost(url.host)) {
            throw IOException("Blocked private host: ${url.host}")
        }
        // OkHttp resolves after this interceptor; resolve here to catch DNS names that map to LAN.
        val addresses = runCatching { InetAddress.getAllByName(url.host) }.getOrNull() ?: return
        if (addresses.any(::isBlockedAddress)) {
            throw IOException("Blocked private address: ${url.host}")
        }
    }

    fun isBlockedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        val bytes = address.address
        if (address is Inet4Address && bytes.size == 4) {
            val first = bytes[0].toInt() and 0xff
            val second = bytes[1].toInt() and 0xff
            // Carrier-grade NAT and the benchmarking range are not covered by isSiteLocalAddress.
            if (first == 100 && second in 64..127) return true
            if (first == 198 && second in 18..19) return true
        }
        if (address is Inet6Address && bytes.size == 16) {
            // Unique local addresses fc00::/7 (Java's isSiteLocalAddress only covers fec0::/10).
            if ((bytes[0].toInt() and 0xfe) == 0xfc) return true
        }
        return false
    }
}
