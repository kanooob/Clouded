package com.example.data.remote

import com.emc.ecs.nfsclient.nfs.io.Nfs3File
import com.emc.ecs.nfsclient.nfs.io.NfsFileInputStream
import com.emc.ecs.nfsclient.nfs.io.NfsFileOutputStream
import com.emc.ecs.nfsclient.nfs.nfs3.Nfs3
import com.emc.ecs.nfsclient.rpc.CredentialUnix
import com.example.data.prefs.VaultSettings
import com.example.domain.BackupPathSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Client NFSv3 pur Java (sans root) basé sur com.emc.ecs:nfs-client.
 * Sur Linux, pensez à autoriser l'option `insecure` dans /etc/exports si nécessaire
 * car Android ouvre des ports source non privilégiés (> 1024).
 */
class NfsStorageClient {

    private fun validateSettings(settings: VaultSettings) {
        val host = settings.nfsHost.trim()
        if (host.isEmpty() || host.contains("://") || host.contains('/') || host.contains('\\')) {
            throw IllegalArgumentException("Hôte NFS invalide (ex: 192.168.1.50 ou nas.local).")
        }
        val exportPath = settings.nfsExport.trim()
        if (!exportPath.startsWith("/") || exportPath.contains("..")) {
            throw IllegalArgumentException("Chemin d'export NFS invalide (doit commencer par /, ex: /volume1/backups).")
        }
    }

    private fun connectNfs(settings: VaultSettings): Nfs3 {
        validateSettings(settings)
        val credential = CredentialUnix(
            settings.nfsUid.coerceAtLeast(0),
            settings.nfsGid.coerceAtLeast(0),
            null,
        )
        return try {
            Nfs3(
                settings.nfsHost.trim(),
                settings.nfsExport.trim(),
                credential,
                MAX_RETRIES,
            )
        } catch (e: Exception) {
            val detail = e.message ?: e.javaClass.simpleName
            throw IOException(
                "Connexion NFS impossible ($detail). Vérifiez l'IP, le chemin d'export et l'option 'insecure' dans /etc/exports.",
                e,
            )
        }
    }

    private fun normalizeNfsPath(relativePath: String): String {
        val cleaned = relativePath.replace('\\', '/').trim().trim('/')
        if (cleaned.isEmpty()) return "/"
        val parts = cleaned.split('/')
        for (part in parts) {
            if (part == ".." || part == "." || part.contains('\u0000')) {
                throw SecurityException("Chemin NFS hors de l'export autorisé : $part")
            }
        }
        return "/${parts.filter { it.isNotEmpty() }.joinToString("/")}"
    }

    private fun ensureDirectories(nfs: Nfs3, segments: List<String>) {
        var current = ""
        for (rawSegment in segments) {
            val seg = rawSegment.trim().trim('/', '\\')
            if (seg.isEmpty()) continue
            if (seg == ".." || seg == "." || seg.contains('\u0000')) {
                throw SecurityException("Segment NFS invalide : $seg")
            }
            current = "$current/$seg"
            val dir = Nfs3File(nfs, current)
            if (!dir.exists()) {
                dir.mkdir()
                if (!dir.exists()) {
                    throw IOException("Impossible de créer le dossier NFS : $current (vérifiez UID/GID et droits d'écriture).")
                }
            }
        }
    }

    suspend fun testConnection(settings: VaultSettings): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val nfs = connectNfs(settings)
            val probeName = "/.clouded_probe_${UUID.randomUUID().toString().take(8)}.tmp"
            val probeFile = Nfs3File(nfs, probeName)
            try {
                if (!probeFile.exists()) {
                    probeFile.createNewFile()
                }
                NfsFileOutputStream(probeFile).use { dst ->
                    dst.write("clouded-probe".toByteArray(StandardCharsets.UTF_8))
                    dst.flush()
                }
                if (!probeFile.exists()) {
                    throw IOException("Écriture de test non confirmée sur l'export NFS.")
                }
                probeFile.delete()
                if (probeFile.exists()) {
                    throw IOException("Suppression du fichier de test impossible sur l'export NFS.")
                }
            } finally {
                runCatching { if (probeFile.exists()) probeFile.delete() }
            }
            "Export NFS ${settings.nfsHost}:${settings.nfsExport} accessible (lecture, écriture et suppression vérifiées)."
        }
    }

    suspend fun ensureDirectoryHierarchy(
        settings: VaultSettings,
        segments: List<String>,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val nfs = connectNfs(settings)
            ensureDirectories(nfs, segments)
        }
    }

    suspend fun uploadFile(
        settings: VaultSettings,
        remoteRelativePath: String,
        localFile: File,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!localFile.exists() || !localFile.isFile) {
                throw IOException("Fichier local introuvable : ${localFile.name}")
            }
            val nfs = connectNfs(settings)
            val parentSegments = BackupPathSpec.extractParentFolderSegments(remoteRelativePath)
            if (parentSegments.isNotEmpty()) {
                ensureDirectories(nfs, parentSegments)
            }
            val targetPath = normalizeNfsPath(remoteRelativePath)
            val tempPath = buildTempSiblingNfsPath(targetPath)
            val tempFile = Nfs3File(nfs, tempPath)
            val target = Nfs3File(nfs, targetPath)
            try {
                if (!tempFile.exists()) {
                    tempFile.createNewFile()
                }
                NfsFileOutputStream(tempFile).use { dst ->
                    localFile.inputStream().use { src ->
                        src.copyTo(dst, bufferSize = STREAM_BUFFER_BYTES)
                        dst.flush()
                    }
                }
                if (!tempFile.renameTo(target)) {
                    throw IOException("Échec du renommage atomique NFS vers $targetPath.")
                }
            } catch (e: Exception) {
                runCatching { if (tempFile.exists()) tempFile.delete() }
                throw e
            }
        }
    }

    suspend fun uploadSmallText(
        settings: VaultSettings,
        remoteRelativePath: String,
        content: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val nfs = connectNfs(settings)
            val parentSegments = BackupPathSpec.extractParentFolderSegments(remoteRelativePath)
            if (parentSegments.isNotEmpty()) {
                ensureDirectories(nfs, parentSegments)
            }
            val targetPath = normalizeNfsPath(remoteRelativePath)
            val tempPath = buildTempSiblingNfsPath(targetPath)
            val tempFile = Nfs3File(nfs, tempPath)
            val target = Nfs3File(nfs, targetPath)
            try {
                if (!tempFile.exists()) {
                    tempFile.createNewFile()
                }
                NfsFileOutputStream(tempFile).use { dst ->
                    dst.write(content.toByteArray(StandardCharsets.UTF_8))
                    dst.flush()
                }
                if (!tempFile.renameTo(target)) {
                    throw IOException("Échec du renommage atomique NFS vers $targetPath.")
                }
            } catch (e: Exception) {
                runCatching { if (tempFile.exists()) tempFile.delete() }
                throw e
            }
        }
    }

    suspend fun getFileSize(
        settings: VaultSettings,
        remoteRelativePath: String,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val nfs = connectNfs(settings)
            val target = Nfs3File(nfs, normalizeNfsPath(remoteRelativePath))
            if (!target.exists()) {
                throw IOException("Fichier NFS introuvable : $remoteRelativePath")
            }
            target.length()
        }
    }

    private fun buildTempSiblingNfsPath(targetPath: String): String {
        val parent = targetPath.substringBeforeLast('/', missingDelimiterValue = "")
        val fileName = targetPath.substringAfterLast('/')
        val tempName = BackupPathSpec.tempUploadName(fileName, UUID.randomUUID().toString().take(8))
        return if (parent.isEmpty()) "/$tempName" else "$parent/$tempName"
    }

    suspend fun downloadSmallText(
        settings: VaultSettings,
        remoteRelativePath: String,
        maxBytes: Int = 256,
    ): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            val nfs = connectNfs(settings)
            val target = Nfs3File(nfs, normalizeNfsPath(remoteRelativePath))
            if (!target.exists()) return@runCatching null
            if (target.length() > maxBytes) return@runCatching null
            NfsFileInputStream(target).use { src ->
                val buffer = ByteArray(maxBytes + 1)
                var offset = 0
                while (offset < buffer.size) {
                    val read = src.read(buffer, offset, buffer.size - offset)
                    if (read <= 0) break
                    offset += read
                }
                if (offset == 0 || offset > maxBytes) return@runCatching null
                String(buffer, 0, offset, StandardCharsets.UTF_8)
            }
        }
    }

    suspend fun listDirectory(
        settings: VaultSettings,
        remoteRelativeDir: String,
    ): Result<List<WebDavResource>> = withContext(Dispatchers.IO) {
        runCatching {
            val nfs = connectNfs(settings)
            val dirPath = normalizeNfsPath(remoteRelativeDir)
            val dir = Nfs3File(nfs, dirPath)
            if (!dir.exists() || !dir.isDirectory) {
                return@runCatching emptyList()
            }
            val children = dir.listFiles() ?: return@runCatching emptyList()
            val formatter = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.FRENCH)
            children.mapNotNull { entry ->
                val name = entry.name
                if (name.isNullOrBlank() || name == "." || name == "..") return@mapNotNull null
                val isDir = runCatching { entry.isDirectory }.getOrDefault(false)
                val size = if (isDir) 0L else runCatching { entry.length() }.getOrDefault(0L)
                val modMillis = runCatching { entry.lastModified() }.getOrDefault(0L)
                WebDavResource(
                    name = name,
                    href = if (dirPath == "/") "/$name" else "$dirPath/$name",
                    isDirectory = isDir,
                    sizeBytes = size,
                    lastModified = if (modMillis > 0L) formatter.format(Date(modMillis)) else null,
                )
            }
        }
    }

    suspend fun listSubdirectories(
        settings: VaultSettings,
        remoteRelativeDir: String,
    ): Result<List<String>> = listDirectory(settings, remoteRelativeDir).map { entries ->
        entries
            .filter { it.isDirectory && it.name.isNotBlank() && it.name != "." && it.name != ".." }
            .map { it.name }
            .distinct()
            .sortedBy { it.lowercase() }
    }

    suspend fun downloadFile(
        settings: VaultSettings,
        remoteRelativePath: String,
        destinationFile: File,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val nfs = connectNfs(settings)
            val target = Nfs3File(nfs, normalizeNfsPath(remoteRelativePath))
            if (!target.exists()) {
                throw IOException("Fichier NFS introuvable : $remoteRelativePath")
            }
            destinationFile.parentFile?.mkdirs()
            val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
            val total = NfsFileInputStream(target).use { src ->
                tempFile.outputStream().use { dst ->
                    val count = src.copyTo(dst, bufferSize = STREAM_BUFFER_BYTES)
                    dst.flush()
                    count
                }
            }
            if (destinationFile.exists()) destinationFile.delete()
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            total
        }
    }

    suspend fun downloadToOutputStream(
        settings: VaultSettings,
        remoteRelativePath: String,
        outputStream: OutputStream,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val nfs = connectNfs(settings)
            val target = Nfs3File(nfs, normalizeNfsPath(remoteRelativePath))
            if (!target.exists()) {
                throw IOException("Fichier NFS introuvable : $remoteRelativePath")
            }
            NfsFileInputStream(target).use { src ->
                val count = src.copyTo(outputStream, bufferSize = STREAM_BUFFER_BYTES)
                outputStream.flush()
                count
            }
        }
    }

    suspend fun deleteResource(
        settings: VaultSettings,
        remoteRelativePath: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val nfs = connectNfs(settings)
            val target = Nfs3File(nfs, normalizeNfsPath(remoteRelativePath))
            if (target.exists()) {
                target.delete()
            }
        }
    }

    suspend fun renameDirectory(
        settings: VaultSettings,
        oldRelativeDir: String,
        newRelativeDir: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val oldPath = normalizeNfsPath(oldRelativeDir)
            val newPath = normalizeNfsPath(newRelativeDir)
            if (oldPath == newPath) return@runCatching false
            val nfs = connectNfs(settings)
            val oldDir = Nfs3File(nfs, oldPath)
            if (!oldDir.exists()) return@runCatching false
            val newDir = Nfs3File(nfs, newPath)
            if (newDir.exists()) {
                throw IOException("Le dossier de destination existe déjà sur le serveur NFS.")
            }
            if (!oldDir.renameTo(newDir)) {
                throw IOException("Impossible de renommer le dossier NFS (vérifiez les droits UID/GID).")
            }
            true
        }
    }

    companion object {
        private const val MAX_RETRIES = 3
        private const val STREAM_BUFFER_BYTES = 64 * 1024
    }
}
