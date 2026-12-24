package com.example.data.local

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.data.remote.WebDavResource
import com.example.domain.BackupPathSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class LocalVaultStorage(
    private val context: Context,
    private val baseInternalDir: File = File(context.filesDir, INTERNAL_VAULT_FOLDER),
) {

    fun internalVaultRoot(): File = baseInternalDir.apply { mkdirs() }

    fun getDisplayLocation(settings: VaultSettings): String {
        if (settings.storageMode != StorageMode.SAF_FOLDER) {
            return "Stockage interne privé de Clouded"
        }
        val treeUri = parseTreeUri(settings) ?: return "Aucun dossier externe sélectionné"
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        return if (!docId.isNullOrBlank()) {
            val readable = docId.substringAfter(':', docId).ifBlank { docId }
            "Dossier externe : $readable"
        } else {
            "Dossier externe personnalisé"
        }
    }

    suspend fun verifyStorage(settings: VaultSettings): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val probeName = ".clouded_probe_${UUID.randomUUID().toString().take(8)}.tmp"
            if (settings.storageMode == StorageMode.SAF_FOLDER) {
                val treeUri = parseTreeUri(settings)
                    ?: throw IOException("Aucun dossier externe n'a encore été sélectionné.")
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
                val probeUri = DocumentsContract.createDocument(
                    context.contentResolver,
                    parentUri,
                    "text/plain",
                    probeName,
                ) ?: throw IOException("Impossible de créer un fichier de test dans le dossier sélectionné.")
                try {
                    val out = context.contentResolver.openOutputStream(probeUri, "w")
                        ?: throw IOException("Impossible d'écrire dans le dossier sélectionné.")
                    out.use { dst ->
                        dst.write("clouded-probe".toByteArray(StandardCharsets.UTF_8))
                        dst.flush()
                    }
                    val deleted = DocumentsContract.deleteDocument(context.contentResolver, probeUri)
                    if (!deleted) {
                        throw IOException("Impossible de supprimer le fichier de test dans le dossier sélectionné.")
                    }
                } finally {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, probeUri) }
                }
                "Dossier externe prêt (${getDisplayLocation(settings)} · lecture, écriture et suppression vérifiées)."
            } else {
                val rootDir = internalVaultRoot()
                val probeFile = File(rootDir, probeName)
                try {
                    probeFile.writeText("clouded-probe", StandardCharsets.UTF_8)
                    if (!probeFile.exists() || !probeFile.delete()) {
                        throw IOException("Impossible d'écrire/supprimer dans le stockage interne de Clouded.")
                    }
                } finally {
                    runCatching { if (probeFile.exists()) probeFile.delete() }
                }
                val usableMb = rootDir.usableSpace / (1024L * 1024L)
                "Stockage interne prêt (${settings.effectiveBackupFolder}/) · $usableMb Mo disponibles."
            }
        }
    }

    suspend fun saveBackup(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        fileName: String,
        sourceFile: File,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(BackupPathSpec.isSafeFileName(fileName)) { "Nom de fichier invalide." }
            if (!sourceFile.exists() || !sourceFile.isFile) {
                throw IOException("Fichier source introuvable : ${sourceFile.name}")
            }
            val segments = BackupPathSpec.buildRemoteFolderSegments(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                rootFolder = settings.effectiveBackupFolder,
            )
            val treeUri = parseTreeUri(settings)
            if (treeUri != null) {
                saveToTree(treeUri, segments, fileName, sourceFile)
            } else {
                saveToInternal(segments, fileName, sourceFile)
            }
        }
    }

    suspend fun listAppFolders(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUser = BackupPathSpec.sanitizeUser(vaultUser)
            val safeSystem = BackupPathSpec.sanitizeSystem(systemName)
            val folderSegments = BackupPathSpec.backupFolderSegments(settings.effectiveBackupFolder)
            val treeUri = parseTreeUri(settings)
            if (treeUri != null) {
                val segments = folderSegments + listOf(safeUser, safeSystem)
                val systemDocId = findTreeDirectory(treeUri, segments) ?: return@runCatching emptyList()
                listTreeChildren(treeUri, systemDocId)
                    .filter { it.isDirectory }
                    .map { it.name }
            } else {
                val root = internalVaultRoot()
                val systemDir = resolveConfinedFile(
                    root,
                    (folderSegments + listOf(safeUser, safeSystem)).joinToString("/"),
                )
                if (!systemDir.exists() || !systemDir.isDirectory) return@runCatching emptyList()
                systemDir.listFiles()
                    ?.filter { it.isDirectory }
                    ?.map { it.name }
                    .orEmpty()
            }
        }
    }

    suspend fun listBackups(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
    ): Result<List<WebDavResource>> = withContext(Dispatchers.IO) {
        runCatching {
            val segments = BackupPathSpec.buildRemoteFolderSegments(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                rootFolder = settings.effectiveBackupFolder,
            )
            val treeUri = parseTreeUri(settings)
            if (treeUri != null) {
                val dirDocId = findTreeDirectory(treeUri, segments) ?: return@runCatching emptyList()
                listTreeChildren(treeUri, dirDocId)
                    .filter {
                        !it.isDirectory &&
                            BackupPathSpec.isSafeFileName(it.name) &&
                            !BackupPathSpec.isSidecarFile(it.name)
                    }
                    .map { child ->
                        WebDavResource(
                            name = child.name,
                            href = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId).toString(),
                            isDirectory = false,
                            sizeBytes = child.sizeBytes,
                            lastModified = formatLastModified(child.lastModifiedMillis),
                        )
                    }
                    .sortedByDescending {
                        BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L
                    }
            } else {
                val root = internalVaultRoot()
                val appDir = resolveConfinedFile(root, segments.joinToString("/"))
                if (!appDir.exists() || !appDir.isDirectory) return@runCatching emptyList()
                appDir.listFiles()
                    ?.filter {
                        it.isFile &&
                            !it.name.endsWith(".part") &&
                            BackupPathSpec.isSafeFileName(it.name) &&
                            !BackupPathSpec.isSidecarFile(it.name)
                    }
                    ?.map { file ->
                        WebDavResource(
                            name = file.name,
                            href = file.absolutePath,
                            isDirectory = false,
                            sizeBytes = file.length(),
                            lastModified = formatLastModified(file.lastModified()),
                        )
                    }
                    ?.sortedByDescending {
                        BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L
                    }
                    .orEmpty()
            }
        }
    }

    suspend fun saveSidecarSha256(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        backupFileName: String,
        sha256Hex: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedSha = BackupPathSpec.normalizeSha256Hex(sha256Hex)
                ?: throw IllegalArgumentException("Empreinte SHA-256 invalide.")
            require(BackupPathSpec.isSafeFileName(backupFileName)) { "Nom de fichier invalide." }
            val sidecarName = BackupPathSpec.sidecarSha256Name(backupFileName)
            val segments = BackupPathSpec.buildRemoteFolderSegments(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                rootFolder = settings.effectiveBackupFolder,
            )
            val bytes = normalizedSha.toByteArray(StandardCharsets.UTF_8)
            saveSmallMetadataBytes(settings, segments, sidecarName, "text/plain", bytes)
        }
    }

    suspend fun saveManifestJson(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        backupFileName: String,
        manifestJson: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(BackupPathSpec.isSafeFileName(backupFileName)) { "Nom de fichier invalide." }
            val manifestName = BackupPathSpec.manifestFileName(backupFileName)
            val segments = BackupPathSpec.buildRemoteFolderSegments(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                rootFolder = settings.effectiveBackupFolder,
            )
            saveSmallMetadataBytes(
                settings = settings,
                segments = segments,
                fileName = manifestName,
                mimeType = "application/json",
                bytes = manifestJson.toByteArray(StandardCharsets.UTF_8),
            )
        }
    }

    suspend fun readManifestJson(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        backupFileName: String,
        maxBytes: Int = MAX_MANIFEST_BYTES,
    ): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            require(BackupPathSpec.isSafeFileName(backupFileName)) { "Nom de fichier invalide." }
            val manifestName = BackupPathSpec.manifestFileName(backupFileName)
            readSmallMetadataText(settings, vaultUser, systemName, packageId, manifestName, maxBytes)
        }
    }

    suspend fun computeStoredFileStats(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        fileName: String,
    ): Result<Pair<Long, String>> = withContext(Dispatchers.IO) {
        runCatching {
            require(BackupPathSpec.isSafeFileName(fileName)) { "Nom de fichier invalide." }
            val segments = BackupPathSpec.buildRemoteFolderSegments(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                rootFolder = settings.effectiveBackupFolder,
            )
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val treeUri = parseTreeUri(settings)
            val input = if (treeUri != null) {
                val dirDocId = findTreeDirectory(treeUri, segments)
                    ?: throw IOException("Dossier local introuvable pour $packageId")
                val entry = listTreeChildren(treeUri, dirDocId)
                    .firstOrNull { !it.isDirectory && it.name == fileName }
                    ?: throw IOException("Sauvegarde introuvable : $fileName")
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId)
                context.contentResolver.openInputStream(docUri)
                    ?: throw IOException("Impossible de relire $fileName pour vérification.")
            } else {
                val root = internalVaultRoot()
                val file = resolveConfinedFile(root, (segments + fileName).joinToString("/"))
                if (!file.exists() || !file.isFile) {
                    throw IOException("Sauvegarde introuvable : $fileName")
                }
                file.inputStream()
            }
            input.use { src ->
                val buf = ByteArray(STREAM_BUFFER_BYTES)
                while (true) {
                    val read = src.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                    total += read
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            total to sha
        }
    }

    private fun saveSmallMetadataBytes(
        settings: VaultSettings,
        segments: List<String>,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
    ) {
        val treeUri = parseTreeUri(settings)
        if (treeUri != null) {
            var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
            for (segment in segments) {
                currentDocId = ensureTreeDirectory(treeUri, currentDocId, segment)
                    ?: throw IOException("Impossible de créer le dossier local : $segment")
            }
            writeBytesToTreeAtomically(treeUri, currentDocId, fileName, mimeType, bytes)
        } else {
            val root = internalVaultRoot()
            val folder = resolveConfinedFile(root, segments.joinToString("/")).apply { mkdirs() }
            val destination = resolveConfinedFile(root, (segments + fileName).joinToString("/"))
            val tempFile = File(folder, BackupPathSpec.tempUploadName(fileName, UUID.randomUUID().toString().take(8)))
            try {
                tempFile.outputStream().use { dst ->
                    dst.write(bytes)
                    dst.flush()
                }
                if (tempFile.length() != bytes.size.toLong()) {
                    throw IOException("Écriture incomplète de la métadonnée $fileName.")
                }
                if (!tempFile.renameTo(destination)) {
                    tempFile.copyTo(destination, overwrite = true)
                    tempFile.delete()
                }
            } catch (e: Exception) {
                tempFile.delete()
                throw e
            }
        }
    }

    private fun readSmallMetadataText(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        metadataFileName: String,
        maxBytes: Int,
    ): String? {
        val segments = BackupPathSpec.buildRemoteFolderSegments(
            vaultUser = vaultUser,
            system = systemName,
            packageId = packageId,
            rootFolder = settings.effectiveBackupFolder,
        )
        val treeUri = parseTreeUri(settings)
        return if (treeUri != null) {
            val dirDocId = findTreeDirectory(treeUri, segments) ?: return null
            val entry = listTreeChildren(treeUri, dirDocId)
                .firstOrNull { !it.isDirectory && it.name == metadataFileName }
                ?: return null
            if (entry.sizeBytes > maxBytes) return null
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId)
            val input = context.contentResolver.openInputStream(docUri) ?: return null
            input.use { src -> readUtf8UpTo(src, maxBytes) }
        } else {
            val root = internalVaultRoot()
            val file = resolveConfinedFile(root, (segments + metadataFileName).joinToString("/"))
            if (!file.exists() || !file.isFile || file.length() > maxBytes) return null
            file.inputStream().use { src -> readUtf8UpTo(src, maxBytes) }
        }
    }

    private fun readUtf8UpTo(src: java.io.InputStream, maxBytes: Int): String? {
        val buffer = ByteArray(maxBytes + 1)
        var offset = 0
        while (offset < buffer.size) {
            val read = src.read(buffer, offset, buffer.size - offset)
            if (read <= 0) break
            offset += read
        }
        if (offset == 0 || offset > maxBytes) return null
        return String(buffer, 0, offset, StandardCharsets.UTF_8)
    }

    suspend fun readSidecarSha256(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        backupFileName: String,
        maxBytes: Int = MAX_SIDECAR_BYTES,
    ): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            require(BackupPathSpec.isSafeFileName(backupFileName)) { "Nom de fichier invalide." }
            val sidecarName = BackupPathSpec.sidecarSha256Name(backupFileName)
            val segments = BackupPathSpec.buildRemoteFolderSegments(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                rootFolder = settings.effectiveBackupFolder,
            )
            val treeUri = parseTreeUri(settings)
            val rawText = if (treeUri != null) {
                val dirDocId = findTreeDirectory(treeUri, segments) ?: return@runCatching null
                val entry = listTreeChildren(treeUri, dirDocId)
                    .firstOrNull { !it.isDirectory && it.name == sidecarName }
                    ?: return@runCatching null
                if (entry.sizeBytes > maxBytes) return@runCatching null
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId)
                val input = context.contentResolver.openInputStream(docUri) ?: return@runCatching null
                input.use { src ->
                    val buffer = ByteArray(maxBytes)
                    val read = src.read(buffer)
                    if (read <= 0) return@runCatching null
                    String(buffer, 0, read, StandardCharsets.UTF_8)
                }
            } else {
                val root = internalVaultRoot()
                val file = resolveConfinedFile(root, (segments + sidecarName).joinToString("/"))
                if (!file.exists() || !file.isFile || file.length() > maxBytes) return@runCatching null
                file.inputStream().use { src ->
                    val buffer = ByteArray(maxBytes)
                    val read = src.read(buffer)
                    if (read <= 0) return@runCatching null
                    String(buffer, 0, read, StandardCharsets.UTF_8)
                }
            }
            BackupPathSpec.normalizeSha256Hex(rawText)
        }
    }

    suspend fun readBackupToFile(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        fileName: String,
        destinationFile: File,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            require(BackupPathSpec.isSafeFileName(fileName)) { "Nom de fichier demandé invalide." }
            destinationFile.parentFile?.mkdirs()
            val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
            val segments = BackupPathSpec.buildRemoteFolderSegments(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                rootFolder = settings.effectiveBackupFolder,
            )
            val treeUri = parseTreeUri(settings)
            val copiedBytes = if (treeUri != null) {
                val dirDocId = findTreeDirectory(treeUri, segments)
                    ?: throw IOException("Dossier local introuvable pour $packageId")
                val fileEntry = listTreeChildren(treeUri, dirDocId)
                    .firstOrNull { !it.isDirectory && it.name == fileName }
                    ?: throw IOException("Sauvegarde introuvable : $fileName")
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, fileEntry.documentId)
                val input = context.contentResolver.openInputStream(docUri)
                    ?: throw IOException("Impossible de lire $fileName")
                input.use { src ->
                    tempFile.outputStream().use { dst ->
                        src.copyTo(dst, bufferSize = STREAM_BUFFER_BYTES)
                    }
                }
            } else {
                val root = internalVaultRoot()
                val sourceFile = resolveConfinedFile(root, (segments + fileName).joinToString("/"))
                if (!sourceFile.exists() || !sourceFile.isFile) {
                    throw IOException("Sauvegarde introuvable : $fileName")
                }
                sourceFile.inputStream().use { src ->
                    tempFile.outputStream().use { dst ->
                        src.copyTo(dst, bufferSize = STREAM_BUFFER_BYTES)
                    }
                }
            }

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            copiedBytes
        }
    }

    suspend fun exportBackupToStream(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        fileName: String,
        outputStream: OutputStream,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            require(BackupPathSpec.isSafeFileName(fileName)) { "Nom de fichier invalide." }
            val segments = BackupPathSpec.buildRemoteFolderSegments(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                rootFolder = settings.effectiveBackupFolder,
            )
            val treeUri = parseTreeUri(settings)
            if (treeUri != null) {
                val dirDocId = findTreeDirectory(treeUri, segments)
                    ?: throw IOException("Dossier local introuvable pour $packageId")
                val fileEntry = listTreeChildren(treeUri, dirDocId)
                    .firstOrNull { !it.isDirectory && it.name == fileName }
                    ?: throw IOException("Sauvegarde introuvable : $fileName")
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, fileEntry.documentId)
                val input = context.contentResolver.openInputStream(docUri)
                    ?: throw IOException("Impossible de lire $fileName")
                input.use { src ->
                    src.copyTo(outputStream, bufferSize = STREAM_BUFFER_BYTES)
                }
            } else {
                val root = internalVaultRoot()
                val sourceFile = resolveConfinedFile(root, (segments + fileName).joinToString("/"))
                if (!sourceFile.exists() || !sourceFile.isFile) {
                    throw IOException("Sauvegarde introuvable : $fileName")
                }
                sourceFile.inputStream().use { src ->
                    src.copyTo(outputStream, bufferSize = STREAM_BUFFER_BYTES)
                }
            }
        }
    }

    suspend fun deleteBackup(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        fileName: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(BackupPathSpec.isSafeFileName(fileName)) { "Nom de fichier invalide." }
            val segments = BackupPathSpec.buildRemoteFolderSegments(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                rootFolder = settings.effectiveBackupFolder,
            )
            val sidecarName = BackupPathSpec.sidecarSha256Name(fileName)
            val manifestName = BackupPathSpec.manifestFileName(fileName)
            val treeUri = parseTreeUri(settings)
            if (treeUri != null) {
                val dirDocId = findTreeDirectory(treeUri, segments) ?: return@runCatching
                val children = listTreeChildren(treeUri, dirDocId)
                val fileEntry = children.firstOrNull { !it.isDirectory && it.name == fileName }
                if (fileEntry != null) {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, fileEntry.documentId)
                    if (!DocumentsContract.deleteDocument(context.contentResolver, docUri)) {
                        throw IOException("Impossible de supprimer $fileName")
                    }
                }
                listOf(sidecarName, manifestName).forEach { metaName ->
                    val metaEntry = children.firstOrNull { !it.isDirectory && it.name == metaName }
                    if (metaEntry != null) {
                        val metaUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, metaEntry.documentId)
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, metaUri) }
                    }
                }
            } else {
                val root = internalVaultRoot()
                val targetFile = resolveConfinedFile(root, (segments + fileName).joinToString("/"))
                if (targetFile.exists() && !targetFile.delete()) {
                    throw IOException("Impossible de supprimer $fileName")
                }
                listOf(sidecarName, manifestName).forEach { metaName ->
                    val metaFile = resolveConfinedFile(root, (segments + metaName).joinToString("/"))
                    if (metaFile.exists()) {
                        runCatching { metaFile.delete() }
                    }
                }
            }
        }
    }

    suspend fun renameUserFolder(
        settings: VaultSettings,
        oldVaultUser: String,
        newVaultUser: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val safeOld = BackupPathSpec.sanitizeUser(oldVaultUser)
            val safeNew = BackupPathSpec.sanitizeUser(newVaultUser)
            if (safeOld == safeNew) return@runCatching false

            val folderSegments = BackupPathSpec.backupFolderSegments(settings.effectiveBackupFolder)
            val treeUri = parseTreeUri(settings)
            if (treeUri != null) {
                val parentDocId = findTreeDirectory(treeUri, folderSegments) ?: return@runCatching false
                val children = listTreeChildren(treeUri, parentDocId)
                val oldEntry = children.firstOrNull { it.isDirectory && it.name == safeOld }
                    ?: return@runCatching false
                if (children.any { it.isDirectory && it.name == safeNew }) {
                    throw IOException("Un dossier « $safeNew » existe déjà dans ${settings.effectiveBackupFolder}/.")
                }
                val oldDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, oldEntry.documentId)
                val renamedUri = try {
                    DocumentsContract.renameDocument(context.contentResolver, oldDocUri, safeNew)
                } catch (e: Exception) {
                    throw IOException("Le fournisseur de fichiers n'a pas permis de renommer « $safeOld » en « $safeNew ».", e)
                }
                if (renamedUri == null) {
                    throw IOException("Impossible de renommer le dossier « $safeOld » en « $safeNew ».")
                }
                true
            } else {
                val root = internalVaultRoot()
                val oldDir = resolveConfinedFile(root, (folderSegments + safeOld).joinToString("/"))
                if (!oldDir.exists() || !oldDir.isDirectory) return@runCatching false
                val newDir = resolveConfinedFile(root, (folderSegments + safeNew).joinToString("/"))
                if (newDir.exists()) {
                    throw IOException("Un dossier « $safeNew » existe déjà dans ${settings.effectiveBackupFolder}/.")
                }
                newDir.parentFile?.mkdirs()
                if (!oldDir.renameTo(newDir)) {
                    throw IOException("Impossible de renommer le dossier local « $safeOld » en « $safeNew ».")
                }
                true
            }
        }
    }

    private fun saveToInternal(segments: List<String>, fileName: String, sourceFile: File) {
        val root = internalVaultRoot()
        val folder = resolveConfinedFile(root, segments.joinToString("/")).apply { mkdirs() }
        val destination = resolveConfinedFile(root, (segments + fileName).joinToString("/"))
        val tempFile = File(folder, BackupPathSpec.tempUploadName(fileName, UUID.randomUUID().toString().take(8)))
        try {
            val expectedSize = sourceFile.length()
            val written = sourceFile.inputStream().use { src ->
                tempFile.outputStream().use { dst ->
                    val count = src.copyTo(dst, bufferSize = STREAM_BUFFER_BYTES)
                    dst.flush()
                    count
                }
            }
            if (written != expectedSize) {
                throw IOException("Écriture interne incomplète ($written / $expectedSize octets).")
            }
            if (!tempFile.renameTo(destination)) {
                val backupOld = File(folder, "$fileName.old.${UUID.randomUUID().toString().take(6)}.tmp")
                val hadOld = destination.exists() && destination.renameTo(backupOld)
                try {
                    tempFile.copyTo(destination, overwrite = false)
                    tempFile.delete()
                    if (hadOld) backupOld.delete()
                } catch (e: Exception) {
                    if (hadOld && !destination.exists()) backupOld.renameTo(destination)
                    throw e
                }
            }
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        }
    }

    /**
     * Écriture SAF sans troncature sur place : crée systématiquement un nouveau document temporaire,
     * vérifie le nombre d'octets écrits, puis renomme atomiquement vers le nom final (et ne supprime
     * un éventuel ancien document du même nom qu'après validation complète du nouveau).
     */
    private fun saveToTree(
        treeUri: Uri,
        segments: List<String>,
        fileName: String,
        sourceFile: File,
    ) {
        var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        for (segment in segments) {
            currentDocId = ensureTreeDirectory(treeUri, currentDocId, segment)
                ?: throw IOException("Impossible de créer le dossier local : $segment")
        }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
        val tempName = BackupPathSpec.tempUploadName(fileName, UUID.randomUUID().toString().take(8))
        val tempDocUri = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            "application/octet-stream",
            tempName,
        ) ?: throw IOException("Impossible de créer le fichier temporaire local : $tempName")

        try {
            val expectedSize = sourceFile.length()
            val output = context.contentResolver.openOutputStream(tempDocUri, "w")
                ?: throw IOException("Impossible d'ouvrir le fichier temporaire local : $tempName")
            val written = output.use { dst ->
                sourceFile.inputStream().use { src ->
                    val count = src.copyTo(dst, bufferSize = STREAM_BUFFER_BYTES)
                    dst.flush()
                    count
                }
            }
            if (written != expectedSize) {
                throw IOException("Écriture SAF incomplète ($written / $expectedSize octets).")
            }
            commitTempTreeDocument(treeUri, currentDocId, tempDocUri, fileName)
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, tempDocUri) }
            throw e
        }
    }

    private fun writeBytesToTreeAtomically(
        treeUri: Uri,
        parentDocId: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
    ) {
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val tempName = BackupPathSpec.tempUploadName(fileName, UUID.randomUUID().toString().take(8))
        val tempDocUri = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            mimeType,
            tempName,
        ) ?: throw IOException("Impossible de créer le fichier temporaire local : $tempName")
        try {
            val output = context.contentResolver.openOutputStream(tempDocUri, "w")
                ?: throw IOException("Impossible d'ouvrir le fichier temporaire local : $tempName")
            output.use { dst ->
                dst.write(bytes)
                dst.flush()
            }
            commitTempTreeDocument(treeUri, parentDocId, tempDocUri, fileName)
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, tempDocUri) }
            throw e
        }
    }

    private fun commitTempTreeDocument(
        treeUri: Uri,
        parentDocId: String,
        tempDocUri: Uri,
        finalName: String,
    ) {
        val existingFile = listTreeChildren(treeUri, parentDocId)
            .firstOrNull { !it.isDirectory && it.name == finalName }
        var backupOldUri: Uri? = null
        if (existingFile != null) {
            val existingUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, existingFile.documentId)
            val asideName = ".$finalName.old.${UUID.randomUUID().toString().take(6)}.tmp"
            backupOldUri = runCatching {
                DocumentsContract.renameDocument(context.contentResolver, existingUri, asideName)
            }.getOrNull()
        }
        val renamedUri = try {
            DocumentsContract.renameDocument(context.contentResolver, tempDocUri, finalName)
        } catch (e: Exception) {
            if (backupOldUri != null) {
                runCatching { DocumentsContract.renameDocument(context.contentResolver, backupOldUri, finalName) }
            }
            throw IOException("Impossible de renommer le fichier temporaire vers $finalName.", e)
        }
        if (renamedUri == null) {
            if (backupOldUri != null) {
                runCatching { DocumentsContract.renameDocument(context.contentResolver, backupOldUri, finalName) }
            }
            throw IOException("Impossible de finaliser le renommage SAF vers $finalName.")
        }
        if (backupOldUri != null) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, backupOldUri) }
        }
    }

    private fun findTreeDirectory(treeUri: Uri, segments: List<String>): String? {
        var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        for (segment in segments) {
            val match = listTreeChildren(treeUri, currentDocId)
                .firstOrNull { it.isDirectory && it.name == segment }
                ?: return null
            currentDocId = match.documentId
        }
        return currentDocId
    }

    private fun ensureTreeDirectory(treeUri: Uri, parentDocId: String, name: String): String? {
        val existing = listTreeChildren(treeUri, parentDocId)
            .firstOrNull { it.isDirectory && it.name == name }
        if (existing != null) return existing.documentId

        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val createdUri = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            name,
        ) ?: return null
        return DocumentsContract.getDocumentId(createdUri)
    }

    private data class TreeChild(
        val documentId: String,
        val name: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val lastModifiedMillis: Long,
    )

    private fun listTreeChildren(treeUri: Uri, parentDocId: String): List<TreeChild> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val results = mutableListOf<TreeChild>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else ""
                val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                val modified = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                if (docId.isNotEmpty() && name.isNotEmpty()) {
                    results.add(
                        TreeChild(
                            documentId = docId,
                            name = name,
                            isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                            sizeBytes = size,
                            lastModifiedMillis = modified,
                        ),
                    )
                }
            }
        }
        return results
    }

    private fun parseTreeUri(settings: VaultSettings): Uri? {
        if (settings.storageMode != StorageMode.SAF_FOLDER) return null
        if (settings.localTreeUri.isBlank()) return null
        return runCatching { Uri.parse(settings.localTreeUri) }
            .getOrNull()
            ?.takeIf { it.scheme == "content" }
    }

    private fun resolveConfinedFile(baseDir: File, relativePath: String): File {
        val canonicalBase = baseDir.canonicalFile
        val candidate = File(canonicalBase, relativePath).canonicalFile
        val basePrefix = canonicalBase.path.trimEnd(File.separatorChar) + File.separator
        if (candidate != canonicalBase && !candidate.path.startsWith(basePrefix)) {
            throw SecurityException("Chemin hors du répertoire du coffre local.")
        }
        return candidate
    }

    private fun formatLastModified(millis: Long): String? {
        if (millis <= 0L) return null
        val formatter = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.FRENCH)
        return formatter.format(Date(millis))
    }

    companion object {
        private const val INTERNAL_VAULT_FOLDER = "local_vault"
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private const val MAX_SIDECAR_BYTES = 256
        private const val MAX_MANIFEST_BYTES = 8 * 1024
    }
}
