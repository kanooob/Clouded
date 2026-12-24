package com.example.data.remote

import com.example.data.prefs.VaultSettings
import com.example.domain.BackupPathSpec
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.EnumSet
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Client SMB2/SMB3 basé sur smbj (compatible NAS Synology/QNAP/TrueNAS, Windows, Samba Linux).
 */
class SmbStorageClient {

    private fun buildClient(): SMBClient {
        val config = SmbConfig.builder()
            .withTimeout(25, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .build()
        return SMBClient(config)
    }

    private fun validateSettings(settings: VaultSettings) {
        val host = settings.smbHost.trim()
        if (host.isEmpty() || host.contains("://") || host.contains('/') || host.contains('\\')) {
            throw IllegalArgumentException("Hôte SMB invalide (ex: 192.168.1.50 ou nas.local).")
        }
        if (settings.smbPort !in 1..65535) {
            throw IllegalArgumentException("Port SMB invalide (1 à 65535, défaut 445).")
        }
        val share = settings.smbShare.trim().trim('/', '\\')
        if (share.isEmpty() || share.contains('/') || share.contains('\\') || share.contains("..")) {
            throw IllegalArgumentException("Nom du partage SMB invalide (ex: backups).")
        }
    }

    private fun toSmbPath(relativePath: String): String {
        val normalized = relativePath.replace('/', '\\').trim().trim('\\')
        if (normalized.isEmpty()) return ""
        val parts = normalized.split('\\')
        for (part in parts) {
            if (part == ".." || part == "." || part.contains('\u0000')) {
                throw SecurityException("Chemin SMB hors du partage autorisé : $part")
            }
        }
        return parts.filter { it.isNotEmpty() }.joinToString("\\")
    }

    private fun <T> withShare(settings: VaultSettings, block: (DiskShare) -> T): T {
        validateSettings(settings)
        val host = settings.smbHost.trim()
        val shareName = settings.smbShare.trim().trim('/', '\\')
        val auth = if (settings.smbUsername.isBlank() && settings.smbPassword.isBlank()) {
            AuthenticationContext.anonymous()
        } else {
            AuthenticationContext(
                settings.smbUsername.trim(),
                settings.smbPassword.toCharArray(),
                settings.smbDomain.trim().ifEmpty { null },
            )
        }

        val client = buildClient()
        try {
            client.connect(host, settings.smbPort).use { connection ->
                val session = connection.authenticate(auth)
                session.use { s ->
                    val share = s.connectShare(shareName) as? DiskShare
                        ?: throw IOException("Le partage « $shareName » n'est pas un partage de fichiers SMB.")
                    share.use { diskShare ->
                        return block(diskShare)
                    }
                }
            }
        } finally {
            runCatching { client.close() }
        }
    }

    private fun ensureDirectories(share: DiskShare, segments: List<String>) {
        var current = ""
        for (rawSegment in segments) {
            val seg = rawSegment.trim().trim('/', '\\')
            if (seg.isEmpty()) continue
            if (seg == ".." || seg == "." || seg.contains('\u0000')) {
                throw SecurityException("Segment SMB invalide : $seg")
            }
            current = if (current.isEmpty()) seg else "$current\\$seg"
            if (!share.folderExists(current)) {
                share.mkdir(current)
            }
        }
    }

    suspend fun testConnection(settings: VaultSettings): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withShare(settings) { share ->
                val probeName = ".clouded_probe_${UUID.randomUUID().toString().take(8)}.tmp"
                try {
                    val file = share.openFile(
                        probeName,
                        EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE),
                        EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OVERWRITE_IF,
                        null,
                    )
                    file.use { remoteFile ->
                        remoteFile.outputStream.use { dst ->
                            dst.write("clouded-probe".toByteArray(StandardCharsets.UTF_8))
                            dst.flush()
                        }
                    }
                    if (!share.fileExists(probeName)) {
                        throw IOException("Écriture de test non confirmée sur le partage SMB.")
                    }
                    share.rm(probeName)
                } finally {
                    runCatching { if (share.fileExists(probeName)) share.rm(probeName) }
                }
                "Partage SMB //${settings.smbHost}/${settings.smbShare} accessible (lecture, écriture et suppression vérifiées)."
            }
        }
    }

    suspend fun ensureDirectoryHierarchy(
        settings: VaultSettings,
        segments: List<String>,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            withShare(settings) { share ->
                ensureDirectories(share, segments)
            }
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
            val targetPath = toSmbPath(remoteRelativePath)
            val tempPath = buildTempSiblingSmbPath(targetPath)
            val parentSegments = BackupPathSpec.extractParentFolderSegments(remoteRelativePath)

            withShare(settings) { share ->
                if (parentSegments.isNotEmpty()) {
                    ensureDirectories(share, parentSegments)
                }
                try {
                    val file = share.openFile(
                        tempPath,
                        EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE),
                        EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OVERWRITE_IF,
                        null,
                    )
                    file.use { remoteFile ->
                        remoteFile.outputStream.use { dst ->
                            localFile.inputStream().use { src ->
                                src.copyTo(dst, bufferSize = STREAM_BUFFER_BYTES)
                                dst.flush()
                            }
                        }
                    }
                    val toRename = share.openFile(
                        tempPath,
                        EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ),
                        null,
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OPEN,
                        null,
                    )
                    toRename.use { remoteFile ->
                        remoteFile.rename(targetPath, true)
                    }
                } catch (e: Exception) {
                    runCatching { if (share.fileExists(tempPath)) share.rm(tempPath) }
                    throw e
                }
            }
        }
    }

    suspend fun uploadSmallText(
        settings: VaultSettings,
        remoteRelativePath: String,
        content: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val targetPath = toSmbPath(remoteRelativePath)
            val tempPath = buildTempSiblingSmbPath(targetPath)
            val parentSegments = BackupPathSpec.extractParentFolderSegments(remoteRelativePath)
            val bytes = content.toByteArray(StandardCharsets.UTF_8)

            withShare(settings) { share ->
                if (parentSegments.isNotEmpty()) {
                    ensureDirectories(share, parentSegments)
                }
                try {
                    val file = share.openFile(
                        tempPath,
                        EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE),
                        EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OVERWRITE_IF,
                        null,
                    )
                    file.use { remoteFile ->
                        remoteFile.outputStream.use { dst ->
                            dst.write(bytes)
                            dst.flush()
                        }
                    }
                    val toRename = share.openFile(
                        tempPath,
                        EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ),
                        null,
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OPEN,
                        null,
                    )
                    toRename.use { remoteFile ->
                        remoteFile.rename(targetPath, true)
                    }
                } catch (e: Exception) {
                    runCatching { if (share.fileExists(tempPath)) share.rm(tempPath) }
                    throw e
                }
            }
        }
    }

    suspend fun getFileSize(
        settings: VaultSettings,
        remoteRelativePath: String,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val targetPath = toSmbPath(remoteRelativePath)
            withShare(settings) { share ->
                if (!share.fileExists(targetPath)) {
                    throw IOException("Fichier SMB introuvable : $remoteRelativePath")
                }
                share.getFileInformation(targetPath).standardInformation.endOfFile
            }
        }
    }

    private fun buildTempSiblingSmbPath(targetPath: String): String {
        val parent = targetPath.substringBeforeLast('\\', missingDelimiterValue = "")
        val fileName = targetPath.substringAfterLast('\\')
        val tempName = BackupPathSpec.tempUploadName(fileName, UUID.randomUUID().toString().take(8))
        return if (parent.isEmpty()) tempName else "$parent\\$tempName"
    }

    suspend fun downloadSmallText(
        settings: VaultSettings,
        remoteRelativePath: String,
        maxBytes: Int = 256,
    ): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            val targetPath = toSmbPath(remoteRelativePath)
            withShare(settings) { share ->
                if (!share.fileExists(targetPath)) return@withShare null
                val file = share.openFile(
                    targetPath,
                    EnumSet.of(AccessMask.GENERIC_READ),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
                file.use { remoteFile ->
                    remoteFile.inputStream.use { src ->
                        val buffer = ByteArray(maxBytes + 1)
                        var offset = 0
                        while (offset < buffer.size) {
                            val read = src.read(buffer, offset, buffer.size - offset)
                            if (read <= 0) break
                            offset += read
                        }
                        if (offset == 0 || offset > maxBytes) return@withShare null
                        String(buffer, 0, offset, StandardCharsets.UTF_8)
                    }
                }
            }
        }
    }

    suspend fun listDirectory(
        settings: VaultSettings,
        remoteRelativeDir: String,
    ): Result<List<WebDavResource>> = withContext(Dispatchers.IO) {
        runCatching {
            val smbDir = toSmbPath(remoteRelativeDir)
            withShare(settings) { share ->
                if (smbDir.isNotEmpty() && !share.folderExists(smbDir)) {
                    return@withShare emptyList()
                }
                val entries = if (smbDir.isEmpty()) share.list("") else share.list(smbDir)
                val formatter = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.FRENCH)
                entries.mapNotNull { info ->
                    val name = info.fileName
                    if (name.isNullOrBlank() || name == "." || name == "..") return@mapNotNull null
                    val isDir = (info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                    val lastWriteMillis = info.lastWriteTime?.toEpochMillis() ?: 0L
                    val href = if (smbDir.isEmpty()) name else "${remoteRelativeDir.trim('/')}/$name"
                    WebDavResource(
                        name = name,
                        href = href,
                        isDirectory = isDir,
                        sizeBytes = if (isDir) 0L else info.endOfFile,
                        lastModified = if (lastWriteMillis > 0L) formatter.format(Date(lastWriteMillis)) else null,
                    )
                }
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
            val targetPath = toSmbPath(remoteRelativePath)
            destinationFile.parentFile?.mkdirs()
            val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
            val total = withShare(settings) { share ->
                if (!share.fileExists(targetPath)) {
                    throw IOException("Fichier SMB introuvable : $remoteRelativePath")
                }
                val file = share.openFile(
                    targetPath,
                    EnumSet.of(AccessMask.GENERIC_READ),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
                file.use { remoteFile ->
                    remoteFile.inputStream.use { src ->
                        tempFile.outputStream().use { dst ->
                            val count = src.copyTo(dst, bufferSize = STREAM_BUFFER_BYTES)
                            dst.flush()
                            count
                        }
                    }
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
            val targetPath = toSmbPath(remoteRelativePath)
            withShare(settings) { share ->
                if (!share.fileExists(targetPath)) {
                    throw IOException("Fichier SMB introuvable : $remoteRelativePath")
                }
                val file = share.openFile(
                    targetPath,
                    EnumSet.of(AccessMask.GENERIC_READ),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
                file.use { remoteFile ->
                    remoteFile.inputStream.use { src ->
                        val count = src.copyTo(outputStream, bufferSize = STREAM_BUFFER_BYTES)
                        outputStream.flush()
                        count
                    }
                }
            }
        }
    }

    suspend fun deleteResource(
        settings: VaultSettings,
        remoteRelativePath: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val targetPath = toSmbPath(remoteRelativePath)
            withShare(settings) { share ->
                if (share.fileExists(targetPath)) {
                    share.rm(targetPath)
                }
            }
        }
    }

    suspend fun renameDirectory(
        settings: VaultSettings,
        oldRelativeDir: String,
        newRelativeDir: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val oldPath = toSmbPath(oldRelativeDir)
            val newPath = toSmbPath(newRelativeDir)
            if (oldPath == newPath) return@runCatching false
            withShare(settings) { share ->
                if (!share.folderExists(oldPath)) {
                    return@withShare false
                }
                if (share.folderExists(newPath)) {
                    throw IOException("Le dossier de destination existe déjà sur le partage SMB.")
                }
                val directory = share.openDirectory(
                    oldPath,
                    EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.of(SMB2CreateOptions.FILE_DIRECTORY_FILE),
                )
                directory.use { dir ->
                    dir.rename(newPath, false)
                }
                true
            }
        }
    }

    companion object {
        private const val STREAM_BUFFER_BYTES = 64 * 1024
    }
}
