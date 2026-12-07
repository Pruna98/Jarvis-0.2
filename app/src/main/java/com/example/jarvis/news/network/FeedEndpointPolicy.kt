package com.example.jarvis.news.network

import com.example.jarvis.news.data.NewsSourceEntity
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale

data class ApprovedFeedEndpoint(
    val sourceId: String,
    val uri: URI,
    val host: String,
    val port: Int
)

class FeedPolicyException(message: String) : IllegalArgumentException(message)

object FeedEndpointPolicy {
    fun validate(source: NewsSourceEntity): ApprovedFeedEndpoint {
        if (!source.enabled || source.approvedAt == null) {
            throw FeedPolicyException("Feed source is not approved and enabled")
        }
        val uri = try {
            URI(source.feedUrl.trim())
        } catch (error: Exception) {
            throw FeedPolicyException("Feed URL is malformed")
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https") {
            throw FeedPolicyException("Only HTTPS feed endpoints are enabled")
        }
        if (uri.rawUserInfo != null || uri.rawFragment != null || uri.rawQuery != null) {
            throw FeedPolicyException("Feed URL must not contain credentials, query parameters or fragments")
        }
        val host = uri.host?.lowercase(Locale.ROOT)
            ?: throw FeedPolicyException("Feed URL has no valid host")
        val approvedHost = source.allowedHost.trim().lowercase(Locale.ROOT)
        if (host != approvedHost) {
            throw FeedPolicyException("Feed host does not exactly match the approved host")
        }
        val port = if (uri.port == -1) 443 else uri.port
        if (port != 443) {
            throw FeedPolicyException("Only the standard HTTPS port is approved")
        }
        if (uri.userInfo != null || uri.rawPath.isNullOrBlank()) {
            throw FeedPolicyException("Feed URL authority or path is invalid")
        }
        return ApprovedFeedEndpoint(source.sourceId, uri, host, port)
    }
}

/**
 * Conservative destination filter. A hostname is rejected if even one DNS
 * answer is non-public; this avoids accepting mixed public/private DNS answers.
 */
object PublicAddressPolicy {
    fun requireAllPublic(addresses: List<InetAddress>) {
        if (addresses.isEmpty()) throw FeedPolicyException("DNS returned no addresses")
        if (addresses.any { !isPublic(it) }) {
            throw FeedPolicyException("DNS returned a non-public or reserved address")
        }
    }

    fun isPublic(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) return false

        return when (address) {
            is Inet4Address -> isPublicIpv4(address.address)
            is Inet6Address -> isPublicIpv6(address.address)
            else -> false
        }
    }

    private fun isPublicIpv4(bytes: ByteArray): Boolean {
        val a = bytes[0].toInt() and 0xff
        val b = bytes[1].toInt() and 0xff
        val c = bytes[2].toInt() and 0xff
        return when {
            a == 0 -> false                         // 0.0.0.0/8
            a == 10 -> false                        // RFC1918
            a == 100 && b in 64..127 -> false       // shared address space
            a == 127 -> false                       // loopback
            a == 169 && b == 254 -> false           // link-local
            a == 172 && b in 16..31 -> false        // RFC1918
            a == 192 && b == 0 && c == 0 -> false   // IETF protocol assignments
            a == 192 && b == 0 && c == 2 -> false   // documentation
            a == 192 && b == 88 && c == 99 -> false // deprecated 6to4 relay
            a == 192 && b == 168 -> false           // RFC1918
            a == 198 && b in 18..19 -> false        // benchmarking
            a == 198 && b == 51 && c == 100 -> false
            a == 203 && b == 0 && c == 113 -> false
            a >= 224 -> false                       // multicast and reserved
            else -> true
        }
    }

    private fun isPublicIpv6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        // Reject IPv4-mapped IPv6 explicitly.
        val mappedPrefix = ByteArray(10) + byteArrayOf(0xff.toByte(), 0xff.toByte())
        if (bytes.copyOfRange(0, 12).contentEquals(mappedPrefix)) return false

        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        // Global unicast allocation is 2000::/3. Reject all other ranges,
        // including ULA, link-local, multicast, unspecified and IPv4-compatible.
        if ((first and 0xe0) != 0x20) return false

        // Special-purpose/documentation/transition ranges.
        if (first == 0x20 && second == 0x01) {
            val third = bytes[2].toInt() and 0xff
            if (third <= 0x01) return false // 2001:0000::/23 special protocol assignments
            if (third == 0x0d && (bytes[3].toInt() and 0xff) == 0xb8) return false // 2001:db8::/32
        }
        if (first == 0x20 && second == 0x02) return false // 6to4 transition
        if (first == 0x3f && second == 0xff) return false // 3fff::/20 documentation prefix
        return true
    }
}
