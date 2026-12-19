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

    fun buildFileName(
        timestampSeconds: Long,
        appName: String?,
        fallbackPackage: String,
        extension: String?,
    ): String {
        val normalizedApp = sanitizeAppName(appName, fallbackPackage)
        val normalizedExt = sanitizeExtension(extension)
        return "$timestampSeconds-$normalizedApp.$normalizedExt"
    }

    fun buildRemoteFolderSegments(
        vaultUser: String?,
        system: String?,
        packageId: String,
    ): List<String> {
        return listOf(
            ROOT_FOLDER,
            sanitizeUser(vaultUser),
            sanitizeSystem(system),
            sanitizePackageId(packageId),
        )
    }

    fun buildRemoteFolderPath(
        vaultUser: String?,
        system: String?,
        packageId: String,
    ): String = buildRemoteFolderSegments(vaultUser, system, packageId).joinToString("/")

    fun buildRemoteFilePath(
        vaultUser: String?,
        system: String?,
        packageId: String,
        fileName: String,
    ): String = "${buildRemoteFolderPath(vaultUser, system, packageId)}/$fileName"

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
}
