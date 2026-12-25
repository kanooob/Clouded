package com.example.data.remote

import android.util.Xml
import com.example.data.prefs.ResolvedWebDavConfig
import com.example.data.prefs.VaultSettings
import com.example.domain.BackupPathSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import okio.BufferedSink
import okio.source
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.StringReader
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class WebDavResource(
    val name: String,
    val href: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: String?,
)

class WebDavClient {

    private val baseClient: OkHttpClient = TransportSecurity.defaultBaseClientBuilder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private fun clientFor(
        config: ResolvedWebDavConfig,
        endpointUrl: HttpUrl,
        allowInsecureLocalHttp: Boolean,
    ): OkHttpClient {
        val builder = TransportSecurity.applyClientPolicy(
            builder = baseClient.newBuilder(),
            endpointScheme = endpointUrl.scheme,
            allowInsecureLocalHttp = allowInsecureLocalHttp,
            allowedCleartextHosts = setOf(endpointUrl.host),
        )
        if (config.username.isNotBlank() || config.password.isNotBlank()) {
            builder.authenticator(WebDavAuthenticator(config.username, config.password))
        }
        return builder.build()
    }

    private fun buildEndpointUrl(baseUrl: String, relativePath: String, isDirectory: Boolean): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val cleanRel = relativePath.trim().trim('/')
        if (cleanRel.isEmpty()) {
            return if (isDirectory) "$cleanBase/" else cleanBase
        }
        val baseHttp = cleanBase.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("URL WebDAV invalide : $baseUrl")
        val builder = baseHttp.newBuilder()
        cleanRel.split('/').filter { it.isNotEmpty() }.forEach { segment ->
            if (segment == ".." || segment.contains('\\') || segment.contains('\u0000')) {
                throw SecurityException("Segment de chemin invalide : $segment")
            }
            builder.addPathSegment(segment)
        }
        if (isDirectory) {
            builder.addPathSegment("")
        }
        return builder.build().toString()
    }

    private fun prepareRequest(settings: VaultSettings): Pair<ResolvedWebDavConfig, OkHttpClient> {
        val config = settings.resolvedWebDavConfig()
        val endpointUrl = TransportSecurity.validateEndpointUrl(
            rawUrl = config.url,
            allowInsecureLocalHttp = settings.allowInsecureLocalHttp,
            label = settings.storageMode.shortLabel,
        )
        return config to clientFor(
            config = config,
            endpointUrl = endpointUrl,
            allowInsecureLocalHttp = settings.allowInsecureLocalHttp,
        )
    }

    internal fun executeWithSafeRedirects(
        client: OkHttpClient,
        initialRequest: Request,
        maxHops: Int = MAX_REDIRECT_HOPS,
    ): Response {
        var currentRequest = initialRequest
        var hops = 0
        while (true) {
            val response = client.newCall(currentRequest).execute()
            val code = response.code
            if (code !in REDIRECT_CODES) {
                return response
            }
            val location = response.header("Location")
            if (location.isNullOrBlank()) {
                return response
            }
            if (hops >= maxHops) {
                response.close()
                throw IOException("Trop de redirections WebDAV (max $maxHops).")
            }
            val nextUrl = resolveSafeRedirectUrl(currentRequest.url, location)
                ?: run {
                    response.close()
                    throw IOException("URL de redirection WebDAV invalide : $location")
                }
            response.close()

            val nextBuilder = currentRequest.newBuilder().url(nextUrl)
            if (!shouldKeepAuthorization(currentRequest.url, nextUrl)) {
                nextBuilder.removeHeader("Authorization")
            }
            currentRequest.header("Destination")?.let { dest ->
                dest.toHttpUrlOrNull()?.let { destUrl ->
                    if (currentRequest.url.scheme.equals("http", ignoreCase = true) &&
                        nextUrl.scheme.equals("https", ignoreCase = true) &&
                        destUrl.host.equals(nextUrl.host, ignoreCase = true)
                    ) {
                        val upgradedDest = destUrl.newBuilder().scheme("https").port(nextUrl.port).build()
                        nextBuilder.header("Destination", upgradedDest.toString())
                    }
                }
            }
            if (code == 303 && currentRequest.method != "GET" && currentRequest.method != "HEAD") {
                nextBuilder.method("GET", null)
            }
            currentRequest = nextBuilder.build()
            hops++
        }
    }

    suspend fun testConnection(settings: VaultSettings): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val (config, client) = prepareRequest(settings)
            val rootUrl = buildEndpointUrl(config.url, "", isDirectory = true)
            val propfindRequest = Request.Builder()
                .url(rootUrl)
                .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE))
                .header("Depth", "0")
                .build()

            executeWithSafeRedirects(client, propfindRequest).use { response ->
                if (!response.isSuccessful && response.code != 207) {
                    throw IOException("Échec de connexion ${settings.storageMode.shortLabel} (${response.code} ${response.message})")
                }
            }

            val probeName = ".clouded_probe_${UUID.randomUUID().toString().take(8)}.tmp"
            val probeUrl = buildEndpointUrl(config.url, probeName, isDirectory = false)
            try {
                val putProbe = Request.Builder()
                    .url(probeUrl)
                    .put("clouded-probe".toRequestBody(TEXT_PLAIN_MEDIA_TYPE))
                    .build()
                executeWithSafeRedirects(client, putProbe).use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Échec test d'écriture ${settings.storageMode.shortLabel} (${response.code} ${response.message})")
                    }
                }
                val delProbe = Request.Builder()
                    .url(probeUrl)
                    .delete()
                    .build()
                executeWithSafeRedirects(client, delProbe).use { response ->
                    if (!response.isSuccessful && response.code != 404) {
                        throw IOException("Échec test de suppression ${settings.storageMode.shortLabel} (${response.code} ${response.message})")
                    }
                }
            } finally {
                runCatching {
                    executeWithSafeRedirects(client, Request.Builder().url(probeUrl).delete().build()).close()
                }
            }
            "Connexion ${settings.storageMode.shortLabel} réussie (lecture, écriture et suppression vérifiées)."
        }
    }

    suspend fun ensureDirectoryHierarchy(
        settings: VaultSettings,
        segments: List<String>,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val (config, client) = prepareRequest(settings)
            ensureDirectoryHierarchyInternal(client, config.url, segments)
        }
    }

    private fun ensureDirectoryHierarchyInternal(
        client: OkHttpClient,
        baseUrl: String,
        segments: List<String>,
    ) {
        var cumulative = ""
        for (segment in segments) {
            val cleanSegment = segment.trim('/')
            if (cleanSegment.isEmpty()) continue
            cumulative = if (cumulative.isEmpty()) cleanSegment else "$cumulative/$cleanSegment"
            val dirUrl = buildEndpointUrl(baseUrl, cumulative, isDirectory = true)
            val mkcolRequest = Request.Builder()
                .url(dirUrl)
                .method("MKCOL", EMPTY_BODY)
                .build()

            executeWithSafeRedirects(client, mkcolRequest).use { response ->
                val code = response.code
                val ok = code in listOf(200, 201, 204, 405)
                if (!ok) {
                    throw IOException("MKCOL échoué sur $cumulative ($code ${response.message})")
                }
            }
        }
    }

    suspend fun uploadFile(
        settings: VaultSettings,
        remoteRelativePath: String,
        localFile: File,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val (config, client) = prepareRequest(settings)
            if (!localFile.exists() || !localFile.isFile) {
                throw IOException("Fichier local introuvable : ${localFile.name}")
            }
            val tempRelativePath = buildTempSiblingPath(remoteRelativePath)
            val tempUrl = buildEndpointUrl(config.url, tempRelativePath, isDirectory = false)
            val targetUrl = buildEndpointUrl(config.url, remoteRelativePath, isDirectory = false)
            val streamingBody = StreamingFileRequestBody(localFile, OCTET_STREAM_MEDIA_TYPE)

            try {
                val putRequest = Request.Builder()
                    .url(tempUrl)
                    .put(streamingBody)
                    .build()
                executeWithSafeRedirects(client, putRequest).use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Échec PUT temporaire (${response.code} ${response.message})")
                    }
                }
                moveFileAtomically(client, tempUrl, targetUrl)
            } catch (e: Exception) {
                runCatching {
                    executeWithSafeRedirects(client, Request.Builder().url(tempUrl).delete().build()).close()
                }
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
            val (config, client) = prepareRequest(settings)
            val tempRelativePath = buildTempSiblingPath(remoteRelativePath)
            val tempUrl = buildEndpointUrl(config.url, tempRelativePath, isDirectory = false)
            val targetUrl = buildEndpointUrl(config.url, remoteRelativePath, isDirectory = false)

            try {
                val putRequest = Request.Builder()
                    .url(tempUrl)
                    .put(content.toRequestBody(TEXT_PLAIN_MEDIA_TYPE))
                    .build()
                executeWithSafeRedirects(client, putRequest).use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Échec PUT métadonnée temporaire (${response.code} ${response.message})")
                    }
                }
                moveFileAtomically(client, tempUrl, targetUrl)
            } catch (e: Exception) {
                runCatching {
                    executeWithSafeRedirects(client, Request.Builder().url(tempUrl).delete().build()).close()
                }
                throw e
            }
        }
    }

    suspend fun headFileSize(
        settings: VaultSettings,
        remoteRelativePath: String,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val (config, client) = prepareRequest(settings)
            val targetUrl = buildEndpointUrl(config.url, remoteRelativePath, isDirectory = false)
            val headRequest = Request.Builder()
                .url(targetUrl)
                .head()
                .build()
            executeWithSafeRedirects(client, headRequest).use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Échec HEAD (${response.code} ${response.message})")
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

    private fun moveFileAtomically(client: OkHttpClient, tempUrl: String, targetUrl: String) {
        val moveRequest = Request.Builder()
            .url(tempUrl)
            .method("MOVE", EMPTY_BODY)
            .header("Destination", targetUrl)
            .header("Overwrite", "T")
            .build()
        executeWithSafeRedirects(client, moveRequest).use { response ->
            if (!response.isSuccessful) {
                throw IOException("Échec MOVE atomique (${response.code} ${response.message})")
            }
        }
    }

    suspend fun downloadSmallText(
        settings: VaultSettings,
        remoteRelativePath: String,
        maxBytes: Int = 256,
    ): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            val (config, client) = prepareRequest(settings)
            val fileUrl = buildEndpointUrl(config.url, remoteRelativePath, isDirectory = false)
            val request = Request.Builder()
                .url(fileUrl)
                .get()
                .build()

            executeWithSafeRedirects(client, request).use { response ->
                if (response.code == 404) return@runCatching null
                if (!response.isSuccessful) {
                    throw IOException("Échec GET empreinte (${response.code} ${response.message})")
                }
                val body = response.body ?: return@runCatching null
                val contentLength = body.contentLength()
                if (contentLength > maxBytes) return@runCatching null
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

    suspend fun listDirectory(
        settings: VaultSettings,
        remoteRelativeDir: String,
    ): Result<List<WebDavResource>> = withContext(Dispatchers.IO) {
        runCatching {
            val (config, client) = prepareRequest(settings)
            val dirUrl = buildEndpointUrl(config.url, remoteRelativeDir, isDirectory = true)
            val propfindRequest = Request.Builder()
                .url(dirUrl)
                .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE))
                .header("Depth", "1")
                .build()

            executeWithSafeRedirects(client, propfindRequest).use { response ->
                if (response.code == 404) {
                    return@runCatching emptyList()
                }
                if (!response.isSuccessful && response.code != 207) {
                    throw IOException("Échec PROPFIND (${response.code} ${response.message})")
                }
                val xml = response.body?.string().orEmpty()
                if (xml.isBlank()) return@runCatching emptyList()
                val requestedPath = dirUrl.toHttpUrlOrNull()?.encodedPath?.trimEnd('/') ?: ""
                parsePropfindXml(xml, requestedPath)
            }
        }
    }

    suspend fun listSubdirectories(
        settings: VaultSettings,
        remoteRelativeDir: String,
    ): Result<List<String>> = listDirectory(settings, remoteRelativeDir).map { resources ->
        resources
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
            val (config, client) = prepareRequest(settings)
            destinationFile.parentFile?.mkdirs()
            val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
            val fileUrl = buildEndpointUrl(config.url, remoteRelativePath, isDirectory = false)
            val request = Request.Builder()
                .url(fileUrl)
                .get()
                .build()

            var totalBytes = 0L
            executeWithSafeRedirects(client, request).use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Échec GET (${response.code} ${response.message})")
                }
                val body = response.body ?: throw IOException("Réponse vide du serveur ${settings.storageMode.shortLabel}")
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

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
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
            val (config, client) = prepareRequest(settings)
            val fileUrl = buildEndpointUrl(config.url, remoteRelativePath, isDirectory = false)
            val request = Request.Builder()
                .url(fileUrl)
                .get()
                .build()

            var totalBytes = 0L
            executeWithSafeRedirects(client, request).use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Échec GET (${response.code} ${response.message})")
                }
                val body = response.body ?: throw IOException("Réponse vide du serveur ${settings.storageMode.shortLabel}")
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

    suspend fun deleteResource(
        settings: VaultSettings,
        remoteRelativePath: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val (config, client) = prepareRequest(settings)
            val targetUrl = buildEndpointUrl(config.url, remoteRelativePath, isDirectory = false)
            val request = Request.Builder()
                .url(targetUrl)
                .delete()
                .build()

            executeWithSafeRedirects(client, request).use { response ->
                if (!response.isSuccessful && response.code != 404) {
                    throw IOException("Échec DELETE (${response.code} ${response.message})")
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
            val (config, client) = prepareRequest(settings)
            val sourceUrl = buildEndpointUrl(config.url, oldRelativeDir, isDirectory = true)
            val destinationUrl = buildEndpointUrl(config.url, newRelativeDir, isDirectory = true)
            val request = Request.Builder()
                .url(sourceUrl)
                .method("MOVE", EMPTY_BODY)
                .header("Destination", destinationUrl)
                .header("Overwrite", "F")
                .build()

            executeWithSafeRedirects(client, request).use { response ->
                when (response.code) {
                    404 -> false
                    412 -> throw IOException("Le dossier de destination existe déjà sur le serveur.")
                    in 200..299 -> true
                    else -> throw IOException("Échec MOVE (${response.code} ${response.message})")
                }
            }
        }
    }

    internal fun parsePropfindXml(xml: String, requestedEncodedPath: String): List<WebDavResource> {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            try {
                setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            } catch (_: Exception) {
                // Ignored if parser implementation disables DOCDECL implicitly
            }
            setInput(StringReader(xml))
        }

        val results = mutableListOf<WebDavResource>()
        var inResponse = false
        var currentTag: String? = null
        var href = ""
        var displayName = ""
        var contentLength = 0L
        var lastModified: String? = null
        var isCollection = false

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val localName = parser.name?.lowercase().orEmpty()
                    when (localName) {
                        "response" -> {
                            inResponse = true
                            href = ""
                            displayName = ""
                            contentLength = 0L
                            lastModified = null
                            isCollection = false
                        }
                        "collection" -> if (inResponse) isCollection = true
                        "href", "displayname", "getcontentlength", "getlastmodified" -> {
                            if (inResponse) currentTag = localName
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inResponse && currentTag != null) {
                        val text = parser.text.orEmpty().trim()
                        when (currentTag) {
                            "href" -> href += text
                            "displayname" -> displayName += text
                            "getcontentlength" -> contentLength = text.toLongOrNull() ?: contentLength
                            "getlastmodified" -> if (text.isNotEmpty()) lastModified = text
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val localName = parser.name?.lowercase().orEmpty()
                    if (localName == currentTag) {
                        currentTag = null
                    } else if (localName == "response" && inResponse) {
                        inResponse = false
                        val normalizedHrefPath = normalizeHrefPath(href)
                        val normalizedReqPath = normalizeHrefPath(requestedEncodedPath)
                        if (normalizedHrefPath.isNotEmpty() && normalizedHrefPath != normalizedReqPath) {
                            val resolvedName = displayName.ifBlank {
                                decodedLastSegment(normalizedHrefPath)
                            }
                            if (resolvedName.isNotBlank()) {
                                results.add(
                                    WebDavResource(
                                        name = resolvedName,
                                        href = href,
                                        isDirectory = isCollection,
                                        sizeBytes = contentLength,
                                        lastModified = lastModified,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return results
    }

    private fun normalizeHrefPath(rawHref: String): String {
        val withoutScheme = if (rawHref.startsWith("http://") || rawHref.startsWith("https://")) {
            rawHref.toHttpUrlOrNull()?.encodedPath ?: rawHref
        } else {
            rawHref
        }
        return withoutScheme.trimEnd('/')
    }

    private fun decodedLastSegment(path: String): String {
        val last = path.substringAfterLast('/')
        return try {
            URLDecoder.decode(last, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            last
        }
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

    private class WebDavAuthenticator(
        private val username: String,
        private val password: String,
    ) : Authenticator {

        private val nonceCounter = AtomicInteger(0)
        private val random = SecureRandom()

        override fun authenticate(route: Route?, response: Response): Request? {
            if (responseCount(response) >= 2) {
                return null
            }
            val challenges = response.challenges()
            val digestChallenge = challenges.firstOrNull { it.scheme.equals("Digest", ignoreCase = true) }
            if (digestChallenge != null) {
                val authHeader = buildDigestHeader(response.request, digestChallenge.authParams)
                    ?: return null
                return response.request.newBuilder()
                    .header("Authorization", authHeader)
                    .build()
            }

            val basicChallenge = challenges.firstOrNull { it.scheme.equals("Basic", ignoreCase = true) }
            if (basicChallenge != null) {
                val credential = Credentials.basic(username, password, StandardCharsets.UTF_8)
                if (response.request.header("Authorization") == credential) {
                    return null
                }
                return response.request.newBuilder()
                    .header("Authorization", credential)
                    .build()
            }
            return null
        }

        private fun buildDigestHeader(request: Request, params: Map<String?, String>): String? {
            val realm = params["realm"] ?: return null
            val nonce = params["nonce"] ?: return null
            val algorithm = params["algorithm"] ?: "MD5"
            val digestAlgo = when {
                algorithm.startsWith("SHA-256", ignoreCase = true) -> "SHA-256"
                algorithm.startsWith("MD5", ignoreCase = true) -> "MD5"
                else -> return null
            }
            val qopOptions = params["qop"]?.split(',')?.map { it.trim() }.orEmpty()
            val qop = if ("auth" in qopOptions) "auth" else null

            val uri = request.url.encodedPath +
                (request.url.encodedQuery?.let { "?$it" }.orEmpty())

            val cnonceBytes = ByteArray(8).also { random.nextBytes(it) }
            val cnonce = cnonceBytes.joinToString("") { "%02x".format(it) }
            val nc = "%08x".format(nonceCounter.incrementAndGet())

            var ha1 = hashHex(digestAlgo, "$username:$realm:$password")
            if (algorithm.endsWith("-sess", ignoreCase = true)) {
                ha1 = hashHex(digestAlgo, "$ha1:$nonce:$cnonce")
            }
            val ha2 = hashHex(digestAlgo, "${request.method}:$uri")

            val responseHash = if (qop != null) {
                hashHex(digestAlgo, "$ha1:$nonce:$nc:$cnonce:$qop:$ha2")
            } else {
                hashHex(digestAlgo, "$ha1:$nonce:$ha2")
            }

            val parts = mutableListOf(
                """username="$username"""",
                """realm="$realm"""",
                """nonce="$nonce"""",
                """uri="$uri"""",
                """algorithm=$algorithm""",
                """response="$responseHash"""",
            )
            if (qop != null) {
                parts += """qop=$qop"""
                parts += """nc=$nc"""
                parts += """cnonce="$cnonce""""
            }
            params["opaque"]?.let { parts += """opaque="$it"""" }
            return "Digest ${parts.joinToString(", ")}"
        }

        private fun hashHex(algo: String, input: String): String {
            val digest = MessageDigest.getInstance(algo).digest(input.toByteArray(StandardCharsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun responseCount(response: Response): Int {
            var count = 1
            var prior = response.priorResponse
            while (prior != null) {
                count++
                prior = prior.priorResponse
            }
            return count
        }
    }

    companion object {
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private const val MAX_REDIRECT_HOPS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val TEXT_PLAIN_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
        private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)
        private val PROPFIND_BODY = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
                <d:prop>
                    <d:displayname/>
                    <d:getcontentlength/>
                    <d:getlastmodified/>
                    <d:resourcetype/>
                </d:prop>
            </d:propfind>
        """.trimIndent()

        /**
         * Résout une redirection WebDAV en autorisant uniquement :
         * - la mise à niveau http -> https
         * - les redirections de même schéma (http->http ou https->https)
         * Tout downgrade https -> http est refusé avec SecurityException.
         */
        internal fun resolveSafeRedirectUrl(currentUrl: HttpUrl, location: String?): HttpUrl? {
            if (location.isNullOrBlank()) return null
            val target = currentUrl.resolve(location.trim()) ?: return null
            if (currentUrl.scheme.equals("https", ignoreCase = true) &&
                target.scheme.equals("http", ignoreCase = true)
            ) {
                throw SecurityException("Redirection non sécurisée refusée (downgrade HTTPS → HTTP vers ${target.host}).")
            }
            if (!target.scheme.equals("https", ignoreCase = true) &&
                !target.scheme.equals("http", ignoreCase = true)
            ) {
                throw SecurityException("Schéma de redirection non supporté : ${target.scheme}")
            }
            return target
        }

        internal fun shouldKeepAuthorization(from: HttpUrl, to: HttpUrl): Boolean {
            if (!from.host.equals(to.host, ignoreCase = true)) return false
            if (from.port == to.port && from.scheme.equals(to.scheme, ignoreCase = true)) return true
            // Autorise la conservation lors d'une montée http -> https sur le même hôte
            return from.scheme.equals("http", ignoreCase = true) &&
                to.scheme.equals("https", ignoreCase = true)
        }
    }
}
