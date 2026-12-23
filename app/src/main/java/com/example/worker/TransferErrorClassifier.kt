package com.example.worker

import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Classifie les erreurs de transfert pour choisir une stratégie de retry adaptée :
 * - Erreurs d'authentification (401/403), de configuration, d'intégrité, de quota ou de sécurité : aucun retry.
 * - Coupures réseau, DNS, timeouts, HTTP 429/5xx : retries longs avec backoff exponentiel.
 */
object TransferErrorClassifier {

    data class RetryDecision(
        val shouldRetry: Boolean,
        val maxAttempts: Int,
        val backoffSeconds: Long,
        val category: Category,
    )

    enum class Category {
        AUTH_FATAL,
        CONFIG_OR_SECURITY_FATAL,
        NETWORK_TRANSIENT,
        GENERIC_TRANSIENT,
    }

    private val NON_RETRYABLE_PATTERNS = listOf(
        "(401 ", " 401 ", "http 401", "unauthorized",
        "(403 ", " 403 ", "http 403", "forbidden",
        "invalidaccesskeyid", "signaturedoesnotmatch", "accessdenied",
        "logon_failure", "status_logon_failure", "auth failed",
        "authentification", "identifiants",
    )

    private val CONFIG_FATAL_PATTERNS = listOf(
        "non configuré", "non configurée",
        "http non chiffré", "clé de chiffrement", "verrouillé",
        "empreinte sha-256", "intégrité", "quota dépassé",
        "espace libre insuffisant", "destination configurée a changé",
        "taille maximale dépassée", "introuvable",
        "(400 ", "(404 ", "(405 ", "(413 ",
    )

    private val NETWORK_TRANSIENT_PATTERNS = listOf(
        "timeout", "timed out", "unreachable", "refused", "reset",
        "broken pipe", "eof", "unknownhost", "unable to resolve host",
        "network is unreachable", "no route to host", "connection",
        "(429 ", "(500 ", "(502 ", "(503 ", "(504 ",
    )

    fun classify(
        throwable: Throwable?,
        message: String,
        attemptCount: Int,
    ): RetryDecision {
        val lower = buildString {
            append(message.lowercase())
            throwable?.message?.let { append(' ').append(it.lowercase()) }
        }
        val className = throwable?.javaClass?.simpleName.orEmpty()

        // 1. Auth errors -> NEVER retry
        if (NON_RETRYABLE_PATTERNS.any { lower.contains(it) }) {
            return RetryDecision(
                shouldRetry = false,
                maxAttempts = 0,
                backoffSeconds = 0L,
                category = Category.AUTH_FATAL,
            )
        }

        // 2. Security / config / integrity / quota -> NEVER retry
        if (className.contains("SecurityException") ||
            className.contains("BackupIntegrityException") ||
            className.contains("BackupEncryptionLockedException") ||
            className.contains("BackupQuotaExceededException") ||
            className.contains("BackupSizeLimitException") ||
            className.contains("InsufficientSpaceException") ||
            CONFIG_FATAL_PATTERNS.any { lower.contains(it) }
        ) {
            return RetryDecision(
                shouldRetry = false,
                maxAttempts = 0,
                backoffSeconds = 0L,
                category = Category.CONFIG_OR_SECURITY_FATAL,
            )
        }

        // 3. Network disconnect / timeout / 5xx -> long retries
        if (throwable is UnknownHostException ||
            throwable is ConnectException ||
            throwable is SocketTimeoutException ||
            throwable is NoRouteToHostException ||
            throwable is InterruptedIOException ||
            NETWORK_TRANSIENT_PATTERNS.any { lower.contains(it) }
        ) {
            val maxAttempts = 6
            return RetryDecision(
                shouldRetry = attemptCount < maxAttempts,
                maxAttempts = maxAttempts,
                backoffSeconds = 60L,
                category = Category.NETWORK_TRANSIENT,
            )
        }

        // 4. Generic transient errors -> limited retries
        val maxAttempts = 3
        return RetryDecision(
            shouldRetry = attemptCount < maxAttempts,
            maxAttempts = maxAttempts,
            backoffSeconds = 30L,
            category = Category.GENERIC_TRANSIENT,
        )
    }
}
