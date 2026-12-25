package com.example.data.remote

import okhttp3.ConnectionSpec
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.util.Locale

/**
 * Politique de sécurité transport (HTTPS par défaut).
 * HTTP en clair n'est autorisé que sur option explicite ET uniquement vers l'hôte
 * exact du serveur configuré sur un réseau local de confiance
 * (loopback, RFC1918, link-local ou domaines locaux .local/.lan/.home.arpa).
 */
object TransportSecurity {

    fun isInsecureHttpUrl(rawUrl: String): Boolean =
        rawUrl.trim().startsWith("http://", ignoreCase = true)

    fun normalizeHost(rawHost: String): String =
        rawHost.trim().trim('[', ']').lowercase(Locale.ROOT)

    fun isPrivateOrLocalHost(rawHost: String): Boolean {
        val host = normalizeHost(rawHost)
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

    fun isCleartextAllowedForRequest(
        url: HttpUrl,
        allowInsecureLocalHttp: Boolean,
        allowedCleartextHosts: Set<String>,
    ): Boolean {
        if (!allowInsecureLocalHttp) return false
        if (!url.scheme.equals("http", ignoreCase = true)) return false
        val requestHost = normalizeHost(url.host)
        if (requestHost.isEmpty()) return false
        if (!isPrivateOrLocalHost(requestHost)) return false
        return allowedCleartextHosts.any { normalizeHost(it) == requestHost }
    }

    fun cleartextGuardInterceptor(
        allowInsecureLocalHttp: Boolean,
        allowedCleartextHosts: Set<String>,
    ): Interceptor {
        val normalizedHosts = allowedCleartextHosts
            .map(::normalizeHost)
            .filter { it.isNotEmpty() && isPrivateOrLocalHost(it) }
            .toSet()

        return Interceptor { chain ->
            val request = chain.request()
            if (request.url.scheme.equals("http", ignoreCase = true) &&
                !isCleartextAllowedForRequest(request.url, allowInsecureLocalHttp, normalizedHosts)
            ) {
                val host = normalizeHost(request.url.host)
                val reason = if (!allowInsecureLocalHttp) {
                    "HTTP non chiffré bloqué vers « $host ». Utilisez https:// ou activez explicitement l'option « réseau local de confiance »."
                } else if (!isPrivateOrLocalHost(host)) {
                    "HTTP non chiffré refusé vers l'hôte public « $host ». Seules les adresses de réseau local privé sont autorisées en HTTP."
                } else {
                    "HTTP non chiffré refusé vers « $host » : seul l'hôte du serveur configuré est autorisé en HTTP."
                }
                throw SecurityException(reason)
            }
            chain.proceed(request)
        }
    }

    fun connectionSpecsFor(allowCleartext: Boolean): List<ConnectionSpec> =
        if (allowCleartext) {
            listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT)
        } else {
            listOf(ConnectionSpec.MODERN_TLS)
        }

    fun applyClientPolicy(
        builder: OkHttpClient.Builder,
        endpointScheme: String,
        allowInsecureLocalHttp: Boolean,
        allowedCleartextHosts: Set<String>,
    ): OkHttpClient.Builder {
        val normalizedHosts = allowedCleartextHosts
            .map(::normalizeHost)
            .filter { it.isNotEmpty() && isPrivateOrLocalHost(it) }
            .toSet()
        val enableCleartext = allowInsecureLocalHttp &&
            endpointScheme.equals("http", ignoreCase = true) &&
            normalizedHosts.isNotEmpty()
        val guard = cleartextGuardInterceptor(
            allowInsecureLocalHttp = enableCleartext,
            allowedCleartextHosts = if (enableCleartext) normalizedHosts else emptySet(),
        )
        return builder
            .connectionSpecs(connectionSpecsFor(enableCleartext))
            .addInterceptor(guard)
            .addNetworkInterceptor(guard)
    }

    /**
     * Base OkHttpClient builder configuration enforcing HTTPS-only by default.
     */
    fun defaultBaseClientBuilder(): OkHttpClient.Builder =
        OkHttpClient.Builder()
            .connectionSpecs(connectionSpecsFor(allowCleartext = false))
}
