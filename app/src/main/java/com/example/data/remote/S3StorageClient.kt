package com.example.data.remote

import android.util.Xml
import com.example.data.prefs.VaultSettings
import com.example.domain.BackupPathSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.StringReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.TreeMap
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Client REST S3-compatible léger avec signature AWS Signature Version 4 (HMAC-SHA256).
 * Compatible AWS S3, MinIO, Cloudflare R2, Backblaze B2 et Scaleway Object Storage.
 */
class S3StorageClient {

    private val baseClient: OkHttpClient = TransportSecurity.defaultBaseClientBuilder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private fun validateSettings(settings: VaultSettings): HttpUrl {
        val parsed = TransportSecurity.validateEndpointUrl(
            rawUrl = settings.s3Endpoint,
            allowInsecureLocalHttp = settings.allowInsecureLocalHttp,
            label = "S3",
        )
        if (settings.s3Bucket.isBlank()) {
            throw IllegalArgumentException("Le nom du bucket S3 est requis.")
        }
        if (settings.s3AccessKey.isBlank() || settings.s3SecretKey.isBlank()) {
            throw IllegalArgumentException("Les clés d'accès S3 (Access Key / Secret Key) sont requises.")
        }
        return parsed
    }

    private fun clientFor(settings: VaultSettings, baseEndpoint: HttpUrl): OkHttpClient {
        val targetHost = buildObjectUrl(settings, baseEndpoint, "").host
        return TransportSecurity.applyClientPolicy(
            builder = baseClient.newBuilder(),
            endpointScheme = baseEndpoint.scheme,
            allowInsecureLocalHttp = settings.allowInsecureLocalHttp,
            allowedCleartextHosts = setOf(targetHost),
        ).build()
    }

    private fun objectKeyFor(settings: VaultSettings, relativePath: String): String {
        val prefix = settings.s3Prefix.trim().trim('/')
        val cleanRel = relativePath.trim().trim('/')
        return when {
            prefix.isEmpty() -> cleanRel
            cleanRel.isEmpty() -> "$prefix/"
            else -> "$prefix/$cleanRel"
        }
    }

    private fun buildObjectUrl(
        settings: VaultSettings,
        baseEndpoint: HttpUrl,
        objectKey: String,
        queryParams: Map<String, String> = emptyMap(),
    ): HttpUrl {
        val bucket = settings.s3Bucket.trim().trim('/')
        val builder = if (settings.s3ForcePathStyle) {
            baseEndpoint.newBuilder()
                .addPathSegment(bucket)
        } else {
            val host = if (baseEndpoint.host.startsWith("$bucket.")) {
                baseEndpoint.host
            } else {
                "$bucket.${baseEndpoint.host}"
            }
            baseEndpoint.newBuilder().host(host)
        }

        if (objectKey.isNotEmpty()) {
            val segments = objectKey.split('/')
            for (seg in segments) {
                if (seg.isNotEmpty()) {
                    builder.addPathSegment(seg)
                }
            }
            if (objectKey.endsWith("/")) {
                builder.addPathSegment("")
            }
        }

        queryParams.forEach { (key, value) ->
            builder.addQueryParameter(key, value)
        }
        return builder.build()
    }

    suspend fun testConnection(settings: VaultSettings): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            val prefix = objectKeyFor(settings, settings.effectiveBackupFolder)
            val url = buildObjectUrl(
                settings = settings,
                baseEndpoint = baseEndpoint,
                objectKey = "",
                queryParams = mapOf(
                    "list-type" to "2",
                    "max-keys" to "1",
                    "prefix" to prefix.trimEnd('/'),
                ),
            )
            val request = signRequest(
                settings = settings,
                method = "GET",
                url = url,
                body = null,
                contentType = null,
                payloadHash = EMPTY_SHA256,
            )
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException(formatHttpError("Échec S3", response.code, response.message, response.body?.string()))
                }
            }
            val probeKey = objectKeyFor(settings, ".clouded_probe_${UUID.randomUUID().toString().take(8)}.tmp")
            val probeContent = "clouded-probe"
            val probeUrl = buildObjectUrl(settings, baseEndpoint, probeKey)
            try {
                val putReq = signRequest(
                    settings = settings,
                    method = "PUT",
                    url = probeUrl,
                    body = probeContent.toRequestBody(TEXT_PLAIN_MEDIA_TYPE),
                    contentType = "text/plain; charset=utf-8",
                    payloadHash = sha256Hex(probeContent),
                )
                client.newCall(putReq).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException(formatHttpError("Échec test d'écriture S3", response.code, response.message, response.body?.string()))
                    }
                }
                val delReq = signRequest(
                    settings = settings,
                    method = "DELETE",
                    url = probeUrl,
                    body = null,
                    contentType = null,
                    payloadHash = EMPTY_SHA256,
                )
                client.newCall(delReq).execute().use { response ->
                    if (!response.isSuccessful && response.code != 404) {
                        throw IOException(formatHttpError("Échec test de suppression S3", response.code, response.message, response.body?.string()))
                    }
                }
            } finally {
                runCatching { deleteObjectByKey(client, settings, baseEndpoint, probeKey) }
            }
            "Bucket S3 « ${settings.s3Bucket} » accessible (lecture, écriture et suppression vérifiées)."
        }
    }

    suspend fun uploadFile(
        settings: VaultSettings,
        remoteRelativePath: String,
        localFile: File,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            if (!localFile.exists() || !localFile.isFile) {
                throw IOException("Fichier local introuvable : ${localFile.name}")
            }
            val tempRelativePath = buildTempSiblingPath(remoteRelativePath)
            val tempKey = objectKeyFor(settings, tempRelativePath)
            val finalKey = objectKeyFor(settings, remoteRelativePath)
            val tempUrl = buildObjectUrl(settings, baseEndpoint, tempKey)
            val payloadHash = sha256File(localFile)
            val body = StreamingFileRequestBody(localFile, OCTET_STREAM_MEDIA_TYPE)
            try {
                val putReq = signRequest(
                    settings = settings,
                    method = "PUT",
                    url = tempUrl,
                    body = body,
                    contentType = "application/octet-stream",
                    payloadHash = payloadHash,
                )
                client.newCall(putReq).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException(formatHttpError("Échec PUT temporaire S3", response.code, response.message, response.body?.string()))
                    }
                }
                copyObjectAndDeleteTemp(client, settings, baseEndpoint, tempKey, finalKey)
            } catch (e: Exception) {
                runCatching { deleteObjectByKey(client, settings, baseEndpoint, tempKey) }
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
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            val tempRelativePath = buildTempSiblingPath(remoteRelativePath)
            val tempKey = objectKeyFor(settings, tempRelativePath)
            val finalKey = objectKeyFor(settings, remoteRelativePath)
            val tempUrl = buildObjectUrl(settings, baseEndpoint, tempKey)
            val payloadHash = sha256Hex(content)
            val body = content.toRequestBody(TEXT_PLAIN_MEDIA_TYPE)
            try {
                val putReq = signRequest(
                    settings = settings,
                    method = "PUT",
                    url = tempUrl,
                    body = body,
                    contentType = "text/plain; charset=utf-8",
                    payloadHash = payloadHash,
                )
                client.newCall(putReq).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException(formatHttpError("Échec PUT métadonnée temporaire S3", response.code, response.message, response.body?.string()))
                    }
                }
                copyObjectAndDeleteTemp(client, settings, baseEndpoint, tempKey, finalKey)
            } catch (e: Exception) {
                runCatching { deleteObjectByKey(client, settings, baseEndpoint, tempKey) }
                throw e
            }
        }
    }

    suspend fun headObjectSize(
        settings: VaultSettings,
        remoteRelativePath: String,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            val key = objectKeyFor(settings, remoteRelativePath)
            val url = buildObjectUrl(settings, baseEndpoint, key)
            val req = signRequest(
                settings = settings,
                method = "HEAD",
                url = url,
                body = null,
                contentType = null,
                payloadHash = EMPTY_SHA256,
            )
            client.newCall(req).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException(formatHttpError("Échec HEAD S3", response.code, response.message, response.body?.string()))
                }
                response.header("Content-Length")?.toLongOrNull() ?: -1L
            }
        }
    }

    private fun buildTempSiblingPath(remoteRelativePath: String): String {
        val normalized = remoteRelativePath.replace('\\', '/').trim('/')
        val parent = normalized.substringBeforeLast('/', missingDelimiterValue = "")
        val fileName = normalized.substringAfterLast('/')
        val tempName = BackupPathSpec.tempUploadName(fileName, UUID.randomUUID().toString().take(8))
        return if (parent.isEmpty()) tempName else "$parent/$tempName"
    }

    private fun copyObjectAndDeleteTemp(
        client: OkHttpClient,
        settings: VaultSettings,
        baseEndpoint: HttpUrl,
        tempKey: String,
        finalKey: String,
    ) {
        val bucket = settings.s3Bucket.trim().trim('/')
        val encodedCopySource = "/$bucket/" + tempKey.split('/').joinToString("/") { awsEncode(it) }
        val destUrl = buildObjectUrl(settings, baseEndpoint, finalKey)
        val copyRequest = signRequest(
            settings = settings,
            method = "PUT",
            url = destUrl,
            body = EMPTY_REQUEST_BODY,
            contentType = null,
            payloadHash = EMPTY_SHA256,
            extraHeaders = mapOf("x-amz-copy-source" to encodedCopySource),
        )
        client.newCall(copyRequest).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(formatHttpError("Échec CopyObject S3", response.code, response.message, response.body?.string()))
            }
        }
        runCatching { deleteObjectByKey(client, settings, baseEndpoint, tempKey) }
    }

    private fun deleteObjectByKey(
        client: OkHttpClient,
        settings: VaultSettings,
        baseEndpoint: HttpUrl,
        key: String,
    ) {
        val delUrl = buildObjectUrl(settings, baseEndpoint, key)
        val delReq = signRequest(
            settings = settings,
            method = "DELETE",
            url = delUrl,
            body = null,
            contentType = null,
            payloadHash = EMPTY_SHA256,
        )
        client.newCall(delReq).execute().close()
    }

    suspend fun downloadSmallText(
        settings: VaultSettings,
        remoteRelativePath: String,
        maxBytes: Int = 256,
    ): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            val key = objectKeyFor(settings, remoteRelativePath)
            val url = buildObjectUrl(settings, baseEndpoint, key)
            val request = signRequest(
                settings = settings,
                method = "GET",
                url = url,
                body = null,
                contentType = null,
                payloadHash = EMPTY_SHA256,
            )
            client.newCall(request).execute().use { response ->
                if (response.code == 404) return@runCatching null
                if (!response.isSuccessful) {
                    throw IOException(formatHttpError("Échec GET empreinte S3", response.code, response.message, response.body?.string()))
                }
                val body = response.body ?: return@runCatching null
                if (body.contentLength() > maxBytes) return@runCatching null
                body.byteStream().use { input ->
                    val buffer = ByteArray(maxBytes + 1)
                    var offset = 0
                    while (offset < buffer.size) {
                        val read = input.read(buffer, offset, buffer.size - offset)
                        if (read <= 0) break
                        offset += read
                    }
                    if (offset == 0 || offset > maxBytes) return@runCatching null
                    String(buffer, 0, offset, StandardCharsets.UTF_8)
                }
            }
        }
    }

    suspend fun listObjects(
        settings: VaultSettings,
        relativePrefix: String,
        delimiter: String? = "/",
    ): Result<S3ListResult> = withContext(Dispatchers.IO) {
        runCatching {
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            val fullPrefix = objectKeyFor(settings, relativePrefix).let {
                if (it.isNotEmpty() && !it.endsWith("/")) "$it/" else it
            }
            val mergedFolders = linkedSetOf<String>()
            val mergedFiles = mutableListOf<WebDavResource>()
            var continuationToken: String? = null
            var pages = 0

            do {
                val query = linkedMapOf(
                    "list-type" to "2",
                    "prefix" to fullPrefix,
                )
                if (!delimiter.isNullOrEmpty()) {
                    query["delimiter"] = delimiter
                }
                if (!continuationToken.isNullOrBlank()) {
                    query["continuation-token"] = continuationToken
                }

                val url = buildObjectUrl(settings, baseEndpoint, "", query)
                val request = signRequest(
                    settings = settings,
                    method = "GET",
                    url = url,
                    body = null,
                    contentType = null,
                    payloadHash = EMPTY_SHA256,
                )
                val page = client.newCall(request).execute().use { response ->
                    val bodyText = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IOException(formatHttpError("Échec ListObjectsV2 S3", response.code, response.message, bodyText))
                    }
                    parseListObjectsXml(bodyText, fullPrefix)
                }
                mergedFolders.addAll(page.folders)
                mergedFiles.addAll(page.files)
                pages++
                continuationToken = if (page.isTruncated && pages < MAX_LIST_PAGES) {
                    page.nextContinuationToken
                } else {
                    null
                }
            } while (!continuationToken.isNullOrBlank())

            S3ListResult(
                folders = mergedFolders.toList(),
                files = mergedFiles,
                isTruncated = false,
                nextContinuationToken = null,
            )
        }
    }

    suspend fun listSubdirectories(
        settings: VaultSettings,
        relativePrefix: String,
    ): Result<List<String>> = listObjects(settings, relativePrefix, delimiter = "/").map { result ->
        result.folders.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }
    }

    suspend fun downloadFile(
        settings: VaultSettings,
        remoteRelativePath: String,
        destinationFile: File,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            destinationFile.parentFile?.mkdirs()
            val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
            val key = objectKeyFor(settings, remoteRelativePath)
            val url = buildObjectUrl(settings, baseEndpoint, key)
            val request = signRequest(
                settings = settings,
                method = "GET",
                url = url,
                body = null,
                contentType = null,
                payloadHash = EMPTY_SHA256,
            )
            var totalBytes = 0L
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException(formatHttpError("Échec GET S3", response.code, response.message, response.body?.string()))
                }
                val body = response.body ?: throw IOException("Réponse vide du serveur S3.")
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        val buffer = ByteArray(STREAM_BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            totalBytes += read
                        }
                        output.flush()
                    }
                }
            }
            if (destinationFile.exists()) destinationFile.delete()
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            totalBytes
        }
    }

    suspend fun downloadToOutputStream(
        settings: VaultSettings,
        remoteRelativePath: String,
        outputStream: OutputStream,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            val key = objectKeyFor(settings, remoteRelativePath)
            val url = buildObjectUrl(settings, baseEndpoint, key)
            val request = signRequest(
                settings = settings,
                method = "GET",
                url = url,
                body = null,
                contentType = null,
                payloadHash = EMPTY_SHA256,
            )
            var totalBytes = 0L
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException(formatHttpError("Échec GET S3", response.code, response.message, response.body?.string()))
                }
                val body = response.body ?: throw IOException("Réponse vide du serveur S3.")
                body.byteStream().use { input ->
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        outputStream.write(buffer, 0, read)
                        totalBytes += read
                    }
                    outputStream.flush()
                }
            }
            totalBytes
        }
    }

    suspend fun deleteObject(
        settings: VaultSettings,
        remoteRelativePath: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            val key = objectKeyFor(settings, remoteRelativePath)
            val url = buildObjectUrl(settings, baseEndpoint, key)
            val request = signRequest(
                settings = settings,
                method = "DELETE",
                url = url,
                body = null,
                contentType = null,
                payloadHash = EMPTY_SHA256,
            )
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 404) {
                    throw IOException(formatHttpError("Échec DELETE S3", response.code, response.message, response.body?.string()))
                }
            }
        }
    }

    suspend fun renamePrefix(
        settings: VaultSettings,
        oldRelativePrefix: String,
        newRelativePrefix: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val baseEndpoint = validateSettings(settings)
            val client = clientFor(settings, baseEndpoint)
            val oldFullPrefix = objectKeyFor(settings, oldRelativePrefix).let {
                if (it.isNotEmpty() && !it.endsWith("/")) "$it/" else it
            }
            val newFullPrefix = objectKeyFor(settings, newRelativePrefix).let {
                if (it.isNotEmpty() && !it.endsWith("/")) "$it/" else it
            }
            if (oldFullPrefix == newFullPrefix) return@runCatching false

            val sourceKeys = listAllObjectKeys(client, settings, baseEndpoint, oldFullPrefix)
            if (sourceKeys.isEmpty()) return@runCatching false

            val existingDestKeys = listAllObjectKeys(client, settings, baseEndpoint, newFullPrefix)
            if (existingDestKeys.isNotEmpty()) {
                throw IOException("Le dossier de destination existe déjà sur S3.")
            }

            val bucket = settings.s3Bucket.trim().trim('/')
            for (oldKey in sourceKeys) {
                val suffix = oldKey.removePrefix(oldFullPrefix)
                val newKey = "$newFullPrefix$suffix"
                val encodedCopySource = "/$bucket/" + oldKey.split('/').joinToString("/") { awsEncode(it) }
                val destUrl = buildObjectUrl(settings, baseEndpoint, newKey)
                val copyRequest = signRequest(
                    settings = settings,
                    method = "PUT",
                    url = destUrl,
                    body = EMPTY_REQUEST_BODY,
                    contentType = null,
                    payloadHash = EMPTY_SHA256,
                    extraHeaders = mapOf("x-amz-copy-source" to encodedCopySource),
                )
                client.newCall(copyRequest).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException(formatHttpError("Échec copie S3", response.code, response.message, response.body?.string()))
                    }
                }
            }

            for (oldKey in sourceKeys) {
                val delUrl = buildObjectUrl(settings, baseEndpoint, oldKey)
                val delRequest = signRequest(
                    settings = settings,
                    method = "DELETE",
                    url = delUrl,
                    body = null,
                    contentType = null,
                    payloadHash = EMPTY_SHA256,
                )
                client.newCall(delRequest).execute().use { response ->
                    if (!response.isSuccessful && response.code != 404) {
                        throw IOException(formatHttpError("Échec suppression ancien objet S3", response.code, response.message, response.body?.string()))
                    }
                }
            }
            true
        }
    }

    private fun listAllObjectKeys(
        client: OkHttpClient,
        settings: VaultSettings,
        baseEndpoint: HttpUrl,
        fullPrefix: String,
    ): List<String> {
        val allKeys = mutableListOf<String>()
        var continuationToken: String? = null
        do {
            val query = linkedMapOf(
                "list-type" to "2",
                "prefix" to fullPrefix,
            )
            if (!continuationToken.isNullOrBlank()) {
                query["continuation-token"] = continuationToken
            }
            val url = buildObjectUrl(settings, baseEndpoint, "", query)
            val request = signRequest(
                settings = settings,
                method = "GET",
                url = url,
                body = null,
                contentType = null,
                payloadHash = EMPTY_SHA256,
            )
            val page = client.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException(formatHttpError("Échec ListObjectsV2 S3", response.code, response.message, bodyText))
                }
                parseListObjectsXml(bodyText, fullPrefix)
            }
            allKeys.addAll(page.files.map { it.href })
            continuationToken = if (page.isTruncated) page.nextContinuationToken else null
        } while (!continuationToken.isNullOrBlank())
        return allKeys
    }

    data class S3ListResult(
        val folders: List<String>,
        val files: List<WebDavResource>,
        val isTruncated: Boolean = false,
        val nextContinuationToken: String? = null,
    )

    internal fun parseListObjectsXml(xml: String, fullPrefix: String): S3ListResult {
        if (xml.isBlank()) return S3ListResult(emptyList(), emptyList())
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            try {
                setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            } catch (_: Exception) {
            }
            setInput(StringReader(xml))
        }

        val folders = linkedSetOf<String>()
        val files = mutableListOf<WebDavResource>()

        var inContents = false
        var inCommonPrefix = false
        var currentTag: String? = null
        var key = ""
        var size = 0L
        var lastModified: String? = null
        var prefixValue = ""
        var isTruncated = false
        var truncatedText = ""
        var nextContinuationToken = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name?.lowercase()) {
                        "contents" -> {
                            inContents = true
                            key = ""
                            size = 0L
                            lastModified = null
                        }
                        "commonprefixes" -> {
                            inCommonPrefix = true
                            prefixValue = ""
                        }
                        "key", "size", "lastmodified", "prefix", "istruncated", "nextcontinuationtoken" -> {
                            currentTag = parser.name?.lowercase()
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text.orEmpty().trim()
                    if (text.isNotEmpty()) {
                        if (inContents) {
                            when (currentTag) {
                                "key" -> key += text
                                "size" -> size = text.toLongOrNull() ?: size
                                "lastmodified" -> lastModified = text
                            }
                        } else if (inCommonPrefix && currentTag == "prefix") {
                            prefixValue += text
                        } else {
                            when (currentTag) {
                                "istruncated" -> truncatedText += text
                                "nextcontinuationtoken" -> nextContinuationToken += text
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val name = parser.name?.lowercase()
                    if (name == currentTag) {
                        currentTag = null
                    }
                    when (name) {
                        "istruncated" -> isTruncated = truncatedText.equals("true", ignoreCase = true)
                        "contents" -> {
                            inContents = false
                            val stripped = key.removePrefix(fullPrefix)
                            if (stripped.isNotBlank() && !stripped.endsWith("/")) {
                                val fileName = stripped.substringAfterLast('/')
                                if (fileName.isNotBlank()) {
                                    files += WebDavResource(
                                        name = fileName,
                                        href = key,
                                        isDirectory = false,
                                        sizeBytes = size,
                                        lastModified = lastModified,
                                    )
                                }
                            }
                        }
                        "commonprefixes" -> {
                            inCommonPrefix = false
                            val stripped = prefixValue.removePrefix(fullPrefix).trim('/')
                            if (stripped.isNotBlank()) {
                                folders += stripped
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        return S3ListResult(
            folders = folders.toList(),
            files = files,
            isTruncated = isTruncated,
            nextContinuationToken = nextContinuationToken.ifBlank { null },
        )
    }

    private fun signRequest(
        settings: VaultSettings,
        method: String,
        url: HttpUrl,
        body: RequestBody?,
        contentType: String?,
        payloadHash: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Request {
        val now = Date()
        val amzDate = amzDateFormat().format(now)
        val dateStamp = dateStampFormat().format(now)
        val region = settings.s3Region.trim().ifBlank { "us-east-1" }

        val hostHeader = if (
            (url.scheme == "http" && url.port == 80) ||
            (url.scheme == "https" && url.port == 443)
        ) {
            url.host
        } else {
            "${url.host}:${url.port}"
        }

        val sessionToken = settings.s3SessionToken.trim()
        val effectiveExtraHeaders = if (sessionToken.isNotEmpty() && extraHeaders.keys.none { it.equals("x-amz-security-token", ignoreCase = true) }) {
            extraHeaders + ("x-amz-security-token" to sessionToken)
        } else {
            extraHeaders
        }

        val canonicalHeadersMap = TreeMap<String, String>()
        canonicalHeadersMap["host"] = hostHeader
        canonicalHeadersMap["x-amz-content-sha256"] = payloadHash
        canonicalHeadersMap["x-amz-date"] = amzDate
        if (!contentType.isNullOrBlank()) {
            canonicalHeadersMap["content-type"] = contentType
        }
        effectiveExtraHeaders.forEach { (key, value) ->
            canonicalHeadersMap[key.lowercase(Locale.ROOT)] = value.trim()
        }

        val canonicalHeaders = canonicalHeadersMap.entries.joinToString("") { (k, v) ->
            "$k:${v.trim()}\n"
        }
        val signedHeaders = canonicalHeadersMap.keys.joinToString(";")

        val canonicalUri = url.encodedPath.ifEmpty { "/" }
        val canonicalQuery = url.queryParameterNames
            .sorted()
            .flatMap { name ->
                url.queryParameterValues(name)
                    .map { value -> "${awsEncode(name)}=${awsEncode(value.orEmpty())}" }
                    .sorted()
            }
            .joinToString("&")

        val canonicalRequest = listOf(
            method,
            canonicalUri,
            canonicalQuery,
            canonicalHeaders,
            signedHeaders,
            payloadHash,
        ).joinToString("\n")

        val credentialScope = "$dateStamp/$region/s3/aws4_request"
        val stringToSign = listOf(
            "AWS4-HMAC-SHA256",
            amzDate,
            credentialScope,
            sha256Hex(canonicalRequest),
        ).joinToString("\n")

        val signingKey = deriveSigningKey(settings.s3SecretKey, dateStamp, region, "s3")
        val signature = hmacSha256(signingKey, stringToSign).toHex()

        val authorization = "AWS4-HMAC-SHA256 Credential=${settings.s3AccessKey}/$credentialScope, " +
            "SignedHeaders=$signedHeaders, Signature=$signature"

        val requestBuilder = Request.Builder()
            .url(url)
            .method(method, body)
            .header("Host", hostHeader)
            .header("x-amz-date", amzDate)
            .header("x-amz-content-sha256", payloadHash)
            .header("Authorization", authorization)

        if (!contentType.isNullOrBlank()) {
            requestBuilder.header("Content-Type", contentType)
        }
        effectiveExtraHeaders.forEach { (key, value) ->
            requestBuilder.header(key, value)
        }
        return requestBuilder.build()
    }

    private fun formatHttpError(prefix: String, code: Int, message: String, xmlBody: String?): String {
        val xmlDetail = parseErrorXml(xmlBody)
        return if (!xmlDetail.isNullOrBlank()) {
            "$prefix ($code $message) : $xmlDetail"
        } else {
            "$prefix ($code $message)"
        }
    }

    internal fun parseErrorXml(xml: String?): String? {
        if (xml.isNullOrBlank()) return null
        return runCatching {
            val code = Regex("<Code>\\s*([^<]+?)\\s*</Code>", RegexOption.IGNORE_CASE)
                .find(xml)?.groupValues?.getOrNull(1)?.trim()
            val msg = Regex("<Message>\\s*([^<]+?)\\s*</Message>", RegexOption.IGNORE_CASE)
                .find(xml)?.groupValues?.getOrNull(1)?.trim()
            when {
                !code.isNullOrBlank() && !msg.isNullOrBlank() -> "$code — $msg"
                !msg.isNullOrBlank() -> msg
                !code.isNullOrBlank() -> code
                else -> null
            }
        }.getOrNull()
    }

    private fun deriveSigningKey(
        secretKey: String,
        dateStamp: String,
        region: String,
        service: String,
    ): ByteArray {
        val kDate = hmacSha256("AWS4$secretKey".toByteArray(StandardCharsets.UTF_8), dateStamp)
        val kRegion = hmacSha256(kDate, region)
        val kService = hmacSha256(kRegion, service)
        return hmacSha256(kService, "aws4_request")
    }

    private fun hmacSha256(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.toHex()
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun awsEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
            .replace("*", "%2A")
            .replace("%7E", "~")

    private fun amzDateFormat(): SimpleDateFormat =
        SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

    private fun dateStampFormat(): SimpleDateFormat =
        SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

    private class StreamingFileRequestBody(
        private val file: File,
        private val contentType: MediaType,
    ) : RequestBody() {
        override fun contentType(): MediaType = contentType
        override fun contentLength(): Long = file.length()
        override fun writeTo(sink: BufferedSink) {
            file.source().use { source ->
                sink.writeAll(source)
            }
        }
    }

    companion object {
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private const val MAX_LIST_PAGES = 50
        private const val EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()
        private val TEXT_PLAIN_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
        private val EMPTY_REQUEST_BODY: RequestBody = object : RequestBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength(): Long = 0L
            override fun writeTo(sink: BufferedSink) = Unit
        }
    }
}
