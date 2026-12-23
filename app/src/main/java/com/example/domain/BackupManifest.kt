package com.example.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

class BackupManifestValidationException(message: String) : SecurityException(message)

@Serializable
data class BackupManifest(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val fileName: String,
    val packageId: String,
    val systemName: String,
    val vaultUser: String,
    val deviceId: String = "",
    val deviceName: String = "",
    val timestampMillis: Long,
    val timestampSeconds: Long,
    val storedSizeBytes: Long,
    val storedSha256: String,
    val plaintextSha256: String,
    val encrypted: Boolean = false,
    val encryptionFormatVersion: Int = 0,
) {
    fun toJson(): String = json.encodeToString(this)

    fun verifyStored(actualSizeBytes: Long, actualSha256Hex: String) {
        if (actualSizeBytes != storedSizeBytes) {
            throw BackupManifestValidationException(
                "Taille incohérente avec le manifeste : attendu $storedSizeBytes octets, reçu $actualSizeBytes octets.",
            )
        }
        val expected = BackupPathSpec.normalizeSha256Hex(storedSha256)
            ?: throw BackupManifestValidationException("Empreinte storedSha256 invalide dans le manifeste.")
        val actual = BackupPathSpec.normalizeSha256Hex(actualSha256Hex)
            ?: throw BackupManifestValidationException("Empreinte SHA-256 calculée invalide.")
        if (!constantTimeHexEquals(expected, actual)) {
            throw BackupManifestValidationException(
                "Intégrité stockée invalide : l'empreinte SHA-256 du fichier ne correspond pas au manifeste.",
            )
        }
    }

    fun verifyPlaintext(actualSha256Hex: String) {
        val expected = BackupPathSpec.normalizeSha256Hex(plaintextSha256)
            ?: throw BackupManifestValidationException("Empreinte plaintextSha256 invalide dans le manifeste.")
        val actual = BackupPathSpec.normalizeSha256Hex(actualSha256Hex)
            ?: throw BackupManifestValidationException("Empreinte SHA-256 en clair invalide.")
        if (!constantTimeHexEquals(expected, actual)) {
            throw BackupManifestValidationException(
                "Intégrité après restauration invalide : le contenu restauré ne correspond pas au manifeste.",
            )
        }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1

        private val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = true
        }

        fun fromJson(raw: String): Result<BackupManifest> = runCatching {
            val parsed = json.decodeFromString<BackupManifest>(raw)
            if (parsed.schemaVersion <= 0 || parsed.schemaVersion > CURRENT_SCHEMA_VERSION) {
                throw BackupManifestValidationException(
                    "Version de manifeste non supportée : ${parsed.schemaVersion}.",
                )
            }
            if (!BackupPathSpec.isSafeFileName(parsed.fileName)) {
                throw BackupManifestValidationException("Nom de fichier invalide dans le manifeste.")
            }
            if (BackupPathSpec.normalizeSha256Hex(parsed.storedSha256) == null) {
                throw BackupManifestValidationException("storedSha256 invalide dans le manifeste.")
            }
            if (BackupPathSpec.normalizeSha256Hex(parsed.plaintextSha256) == null) {
                throw BackupManifestValidationException("plaintextSha256 invalide dans le manifeste.")
            }
            parsed
        }

        private fun constantTimeHexEquals(a: String, b: String): Boolean {
            val ba = a.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
            val bb = b.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
            return java.security.MessageDigest.isEqual(ba, bb)
        }
    }
}
