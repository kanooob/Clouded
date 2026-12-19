package com.example.ipc

import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Utilitaires cryptographiques et contrôles de sécurité IPC côté Clouded.
 */
object IpcSecurity {

    private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")

    /**
     * Retourne l'empreinte SHA-256 canonique (minuscules hex, 64 caractères) des certificats
     * de signature actifs d'un package installé. Pour les signatures multiples, les empreintes
     * individuelles sont triées puis hachées ensemble pour rester déterministes.
     */
    @Suppress("DEPRECATION")
    fun computeSigningCertSha256(context: Context, packageName: String): String? {
        return try {
            val pm = context.packageManager
            val certBytesList: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo ?: return null
                val signers = if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
                signers?.map { it.toByteArray() }.orEmpty()
            } else {
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                info.signatures?.map { it.toByteArray() }.orEmpty()
            }
            if (certBytesList.isEmpty()) return null
            val sortedDigests = certBytesList
                .map { sha256Hex(it) }
                .distinct()
                .sorted()
            if (sortedDigests.size == 1) {
                sortedDigests.first()
            } else {
                sha256Hex(sortedDigests.joinToString(":").toByteArray(StandardCharsets.UTF_8))
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Retourne l'empreinte SHA-256 propre à l'application Clouded courante.
     */
    fun ownSigningCertSha256(context: Context): String? =
        computeSigningCertSha256(context, context.packageName)

    /**
     * Vérifie en temps constant si deux empreintes SHA-256 correspondent.
     */
    fun constantTimeEquals(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        return MessageDigest.isEqual(
            a.lowercase().toByteArray(StandardCharsets.UTF_8),
            b.lowercase().toByteArray(StandardCharsets.UTF_8),
        )
    }

    /**
     * Normalise et valide une empreinte SHA-256 transmise par un appelant.
     */
    fun normalizeSha256(raw: String?): String? {
        val cleaned = raw?.trim()?.lowercase()?.replace(":", "") ?: return null
        return cleaned.takeIf { SHA256_HEX_REGEX.matches(it) }
    }

    /**
     * Hash SHA-256 hex (64 caractères minuscules) d'une chaîne UTF-8 (ex: jeton à usage unique).
     */
    fun sha256String(input: String): String =
        sha256Hex(input.toByteArray(StandardCharsets.UTF_8))

    /**
     * Hash SHA-256 hex d'un tableau d'octets.
     */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.toHexStringCompat()
    }

    /**
     * Calcule le SHA-256 d'un fichier local en streaming (faible empreinte mémoire).
     */
    fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { src ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = src.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().toHexStringCompat()
    }

    /**
     * Formate une empreinte SHA-256 pour un affichage humain lisible (groupes de 2 hex abrégés).
     */
    fun formatFingerprintShort(sha256: String?): String {
        if (sha256.isNullOrBlank()) return "Non épinglée"
        val clean = sha256.uppercase().replace(":", "")
        if (clean.length < 16) return clean
        val start = clean.take(12).chunked(2).joinToString(":")
        val end = clean.takeLast(8).chunked(2).joinToString(":")
        return "$start:…:$end"
    }

    /**
     * Vérifie qu'une URI `content://` appartient strictement au package appelant
     * (protection contre les attaques par "confused deputy" / lecture d'URI étrangère ou interne).
     */
    fun validateCallerOwnedContentUri(
        context: Context,
        uri: Uri,
        callerPackage: String,
    ): Result<Unit> {
        if (uri.scheme != "content") {
            return Result.failure(
                SecurityException("Seul le schéma content:// (FileProvider) est autorisé."),
            )
        }
        val authority = uri.authority?.takeIf { it.isNotBlank() }
            ?: return Result.failure(SecurityException("Autorité URI manquante."))

        val cloudedAuthority = "${context.packageName}.fileprovider"
        if (authority.equals(cloudedAuthority, ignoreCase = true) ||
            authority.startsWith("${context.packageName}.", ignoreCase = true)
        ) {
            return Result.failure(
                SecurityException("Accès interdit aux URI internes de Clouded."),
            )
        }

        val providerInfo = context.packageManager.resolveContentProvider(authority, 0)
            ?: return Result.failure(
                SecurityException("Fournisseur de contenu introuvable pour l'autorité $authority."),
            )

        if (providerInfo.packageName != callerPackage) {
            return Result.failure(
                SecurityException(
                    "L'URI appartient à ${providerInfo.packageName} et non à l'appelant vérifié ($callerPackage).",
                ),
            )
        }
        return Result.success(Unit)
    }

    /**
     * Extrait l'identité non falsifiable du créateur d'un PendingIntent (garantie par AMS).
     */
    fun extractPendingIntentCreator(proof: PendingIntent?): String? {
        if (proof == null) return null
        return proof.creatorPackage?.takeIf { it.isNotBlank() }
    }

    private fun ByteArray.toHexStringCompat(): String {
        val hex = CharArray(size * 2)
        val digits = "0123456789abcdef"
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }
}
