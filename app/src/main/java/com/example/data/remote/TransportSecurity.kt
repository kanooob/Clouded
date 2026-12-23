package com.example.data.remote

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

/**
 * Politique de sécurité transport (HTTPS par défaut).
 * HTTP en clair n'est autorisé que sur option explicite ET uniquement vers un réseau local de confiance
 * (loopback, RFC1918, link-local ou domaines locaux .local/.lan/.home.arpa).
 */
object TransportSecurity {

    fun isInsecureHttpUrl(rawUrl: String): Boolean =
        rawUrl.trim().startsWith("http://", ignoreCase = true)

    fun isPrivateOrLocalHost(rawHost: String): Boolean {
        val host = rawHost.trim().trim('[', ']').lowercase()
        if (host.isEmpty()) return false
        if (host == "localhost" ||
            host.endsWith(".local") ||
            host.endsWith(".lan") ||
            host.endsWith(".home.arpa")
        ) {
            return true
        }

        // Fast numeric IPv4 check (avoids DNS lookup)
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { part -> part.isNotEmpty() && part.all(Char::isDigit) }) {
            val octets = ipv4Parts.map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
            val (a, b) = octets[0] to octets[1]
            return a == 127 ||
                a == 10 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 169 && b == 254)
        }

        // IPv6 literal check (avoids DNS lookup)
        if (host.contains(':')) {
            return try {
                val addr = InetAddress.getByName(host)
                addr.isLoopbackAddress ||
                    addr.isLinkLocalAddress ||
                    addr.isSiteLocalAddress ||
                    isIpv6UniqueLocal(addr.address)
            } catch (_: Exception) {
                false
            }
        }

        return false
    }

    private fun isIpv6UniqueLocal(bytes: ByteArray): Boolean =
        bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC

    fun validateEndpointUrl(
        rawUrl: String,
        allowInsecureLocalHttp: Boolean,
        label: String,
    ): HttpUrl {
        val trimmed = rawUrl.trim()
        val parsed = trimmed.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("URL $label invalide ou non configurée.")
        when (parsed.scheme) {
            "https" -> return parsed
            "http" -> {
                if (!allowInsecureLocalHttp) {
                    throw SecurityException(
                        "HTTP non chiffré bloqué pour $label. Utilisez https:// ou activez explicitement l'option « réseau local de confiance ».",
                    )
                }
                if (!isPrivateOrLocalHost(parsed.host)) {
                    throw SecurityException(
                        "HTTP non chiffré refusé vers l'hôte public « ${parsed.host} ». Seules les adresses de réseau local privé sont autorisées en HTTP.",
                    )
                }
                return parsed
            }
            else -> throw IllegalArgumentException(
                "Protocole non supporté pour $label : utilisez HTTPS.",
            )
        }
    }
}
