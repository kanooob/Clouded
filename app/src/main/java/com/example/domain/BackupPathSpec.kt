package com.example.domain

import java.util.Locale

object BackupPathSpec {

    const val ROOT_FOLDER = "backup"
    const val DEFAULT_USER = "default"
    const val DEFAULT_SYSTEM = "android"
    const val DEFAULT_EXTENSION = "bak"

    private val SEGMENT_REGEX = Regex("[^a-z0-9_-]")
    private val APP_NAME_REGEX = Regex("[^a-z0-9_]")
    private val PACKAGE_REGEX = Regex("[^a-zA-Z0-9._-]")
    private val EXTENSION_REGEX = Regex("[^a-z0-9.]")

    fun sanitizeUser(raw: String?): String {
        val cleaned = raw.orEmpty()
            .trim()
            .lowercase(Locale.ROOT)
            .replace(' ', '_')
            .replace(SEGMENT_REGEX, "")
        return cleaned.ifBlank { DEFAULT_USER }
    }

    fun sanitizeSystem(raw: String?): String {
        val cleaned = raw.orEmpty()
            .trim()
            .lowercase(Locale.ROOT)
            .replace(' ', '_')
            .replace(SEGMENT_REGEX, "")
        return cleaned.ifBlank { DEFAULT_SYSTEM }
    }

    private val STRICT_PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

    fun isValidPackageId(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.contains("..") || trimmed.contains('/') || trimmed.contains('\\')) {
            return false
        }
        return STRICT_PACKAGE_REGEX.matches(trimmed)
    }

    fun sanitizePackageId(raw: String?): String {
        val trimmed = raw.orEmpty().trim()
        if (trimmed.contains("..") || trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\u0000')) {
            return ""
        }
        return trimmed.replace(PACKAGE_REGEX, "")
    }

    fun sanitizeAppName(raw: String?, fallbackPackage: String): String {
        val source = if (!raw.isNullOrBlank()) {
            raw
        } else {
            fallbackPackage.substringAfterLast('.').ifBlank { fallbackPackage }
        }
        val cleaned = source
            .trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\s-]+"), "_")
            .replace(APP_NAME_REGEX, "")
            .replace(Regex("_+"), "_")
            .trim('_')
        return cleaned.ifBlank { "app" }
    }

    fun sanitizeExtension(raw: String?): String {
        val trimmed = raw.orEmpty()
            .trim()
            .lowercase(Locale.ROOT)
            .trimStart('.')
            .replace("..", ".")
            .replace(EXTENSION_REGEX, "")
            .trim('.')
        return trimmed.ifBlank { DEFAULT_EXTENSION }
    }

    fun sanitizeDeviceShortId(raw: String?): String {
        val cleaned = raw.orEmpty()
            .trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]"), "")
            .take(8)
        return cleaned
    }

    fun buildFileName(
        timestampSeconds: Long,
        appName: String?,
        fallbackPackage: String,
        extension: String?,
        deviceShortId: String? = null,
        uniqueSuffix: String? = null,
    ): String {
        val normalizedApp = sanitizeAppName(appName, fallbackPackage)
        val normalizedExt = sanitizeExtension(extension)
        val safeDevice = sanitizeDeviceShortId(deviceShortId)
        val safeSuffix = uniqueSuffix.orEmpty()
            .trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]"), "")
            .take(6)
        return when {
            safeDevice.isNotEmpty() && safeSuffix.isNotEmpty() ->
                "$timestampSeconds-$safeDevice-$safeSuffix-$normalizedApp.$normalizedExt"
            safeDevice.isNotEmpty() ->
                "$timestampSeconds-$safeDevice-$normalizedApp.$normalizedExt"
            safeSuffix.isNotEmpty() ->
                "$timestampSeconds-$safeSuffix-$normalizedApp.$normalizedExt"
            else ->
                "$timestampSeconds-$normalizedApp.$normalizedExt"
        }
    }

    private val FOLDER_SEGMENT_REGEX = Regex("[^a-zA-Z0-9._-]")

    fun sanitizeBackupFolder(raw: String?): String {
        val segments = backupFolderSegments(raw)
        return segments.joinToString("/").ifBlank { ROOT_FOLDER }
    }

    fun backupFolderSegments(raw: String?): List<String> {
        val normalized = raw.orEmpty()
            .replace('\\', '/')
            .trim()
            .trim('/')
        if (normalized.isEmpty()) return listOf(ROOT_FOLDER)
        val cleaned = normalized.split('/')
            .map { seg ->
                seg.trim()
                    .replace('\u0000', ' ')
                    .replace(FOLDER_SEGMENT_REGEX, "_")
                    .trim('.')
            }
            .filter { it.isNotEmpty() && it != "." && it != ".." && !it.contains("..") }
        return cleaned.ifEmpty { listOf(ROOT_FOLDER) }
    }

    fun buildRemoteFolderSegments(
        vaultUser: String?,
        system: String?,
        packageId: String,
        rootFolder: String = ROOT_FOLDER,
    ): List<String> {
        return backupFolderSegments(rootFolder) + listOf(
            sanitizeUser(vaultUser),
            sanitizeSystem(system),
            sanitizePackageId(packageId),
        )
    }

    fun buildRemoteFolderPath(
        vaultUser: String?,
        system: String?,
        packageId: String,
        rootFolder: String = ROOT_FOLDER,
    ): String = buildRemoteFolderSegments(vaultUser, system, packageId, rootFolder).joinToString("/")

    fun buildRemoteFilePath(
        vaultUser: String?,
        system: String?,
        packageId: String,
        fileName: String,
        rootFolder: String = ROOT_FOLDER,
    ): String = "${buildRemoteFolderPath(vaultUser, system, packageId, rootFolder)}/$fileName"

    fun buildSystemFolderPath(
        vaultUser: String?,
        system: String?,
        rootFolder: String = ROOT_FOLDER,
    ): String = (backupFolderSegments(rootFolder) + listOf(sanitizeUser(vaultUser), sanitizeSystem(system))).joinToString("/")

    fun extractParentFolderSegments(remotePath: String): List<String> {
        val normalized = remotePath.replace('\\', '/').trim('/')
        val parts = normalized.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
        return if (parts.size > 1) parts.dropLast(1) else emptyList()
    }

    const val SIDECAR_SHA256_EXTENSION = ".sha256"
    const val SIDECAR_MANIFEST_EXTENSION = ".manifest.json"
    private val SHA256_HEX_REGEX = Regex("^[a-fA-F0-9]{64}$")

    fun isSidecarFile(fileName: String?): Boolean =
        fileName?.endsWith(SIDECAR_SHA256_EXTENSION, ignoreCase = true) == true ||
            fileName?.endsWith(SIDECAR_MANIFEST_EXTENSION, ignoreCase = true) == true ||
            isTempFile(fileName)

    fun isTempFile(fileName: String?): Boolean {
        val lower = fileName?.lowercase(Locale.ROOT) ?: return false
        return lower.endsWith(".part") || lower.endsWith(".tmp")
    }

    fun sidecarSha256Name(fileName: String): String = "$fileName$SIDECAR_SHA256_EXTENSION"

    fun manifestFileName(fileName: String): String = "$fileName$SIDECAR_MANIFEST_EXTENSION"

    fun tempUploadName(fileName: String, token: String): String {
        val safeToken = token.replace(Regex("[^a-zA-Z0-9_-]"), "").take(16).ifBlank { "tmp" }
        return ".$fileName.$safeToken.part"
    }

    fun normalizeSha256Hex(raw: String?): String? {
        val cleaned = raw?.trim().orEmpty()
        return if (SHA256_HEX_REGEX.matches(cleaned)) cleaned.lowercase(Locale.ROOT) else null
    }

    fun isSafeFileName(fileName: String?): Boolean {
        if (fileName.isNullOrBlank()) return false
        if (fileName.contains('/') || fileName.contains('\\')) return false
        if (fileName == "." || fileName == ".." || fileName.contains("..")) return false
        return true
    }

    fun extractUnixTimestampPrefix(fileName: String): Long? {
        val dashIdx = fileName.indexOf('-')
        if (dashIdx <= 0) return null
        return fileName.substring(0, dashIdx).toLongOrNull()
    }

    /**
     * Normalise un préfixe horodaté (10 chiffres = secondes historiques, >=12 chiffres = millisecondes)
     * en millisecondes epoch pour un tri cohérent entre anciens et nouveaux fichiers.
     */
    fun extractTimestampMillis(fileName: String): Long {
        val raw = extractUnixTimestampPrefix(fileName) ?: return 0L
        return if (raw < 100_000_000_000L) raw * 1000L else raw
    }

    /**
     * Extrait l'identifiant court d'appareil depuis `<ts>-<dev8>-<rand>-<app>.<ext>`.
     * Retourne null pour les fichiers historiques `<ts>-<app>.<ext>`.
     */
    fun extractDeviceShortId(fileName: String): String? {
        val parts = fileName.split('-')
        if (parts.size < 4) return null
        if (parts[0].toLongOrNull() == null) return null
        val candidate = parts[1].lowercase(Locale.ROOT)
        return if (candidate.length in 6..8 && candidate.all { it in 'a'..'z' || it in '0'..'9' }) {
            candidate
        } else {
            null
        }
    }
}
