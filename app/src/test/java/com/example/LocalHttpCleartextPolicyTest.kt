package com.example

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.data.remote.S3StorageClient
import com.example.data.remote.TransportSecurity
import com.example.data.remote.WebDavClient
import com.example.ui.components.InsecureHttpWarningSection
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalHttpCleartextPolicyTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var server: HttpServer? = null

    @After
    fun tearDown() {
        server?.stop(0)
        server = null
    }

    private fun startLocalHttpServer(handler: (String, String) -> Pair<Int, String>): Pair<Int, MutableList<String>> {
        val methods = Collections.synchronizedList(mutableListOf<String>())
        val httpServer = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        httpServer.createContext("/") { exchange ->
            val method = exchange.requestMethod.uppercase()
            val path = exchange.requestURI.rawPath
            methods += method
            // Drain request body for PUT/PROPFIND
            exchange.requestBody.use { it.readBytes() }
            val (status, body) = handler(method, path)
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/xml; charset=utf-8")
            if (status == 204) {
                exchange.sendResponseHeaders(204, -1)
            } else {
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        httpServer.start()
        server = httpServer
        return httpServer.address.port to methods
    }

    @Test
    fun networkSecurityConfig_enablesRuntimePerHostPolicyAndKeepsSystemCAsOnly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parser = context.resources.getXml(R.xml.network_security_config)
        var baseConfigCleartext: String? = null
        val certSources = mutableListOf<String>()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "base-config" -> {
                        baseConfigCleartext = parser.getAttributeValue(null, "cleartextTrafficPermitted")
                    }
                    "certificates" -> {
                        parser.getAttributeValue(null, "src")?.let(certSources::add)
                    }
                }
            }
            eventType = parser.next()
        }

        assertEquals("true", baseConfigCleartext)
        assertEquals(listOf("system"), certSources)
    }

    @Test
    fun optionOff_webDavHttpLocalRefusedClearlyWithoutContactingServer() = runTest {
        val (port, methods) = startLocalHttpServer { _, _ -> 207 to "<multistatus/>" }
        val settings = VaultSettings(
            storageMode = StorageMode.WEBDAV,
            webDavUrl = "http://127.0.0.1:$port/dav",
            allowInsecureLocalHttp = false,
        )

        val result = WebDavClient().testConnection(settings)
        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue("Expected SecurityException, got $error", error is SecurityException)
        assertTrue(error?.message?.contains("HTTP non chiffré bloqué") == true)
        assertTrue(methods.isEmpty())
    }

    @Test
    fun optionOn_webDavHttpLocalSucceedsAgainstLocalServer() = runTest {
        val (port, methods) = startLocalHttpServer { method, _ ->
            when (method) {
                "PROPFIND" -> 207 to """<d:multistatus xmlns:d="DAV:"/>"""
                "PUT" -> 201 to ""
                "DELETE" -> 204 to ""
                else -> 405 to ""
            }
        }
        val settings = VaultSettings(
            storageMode = StorageMode.WEBDAV,
            webDavUrl = "http://127.0.0.1:$port/dav",
            allowInsecureLocalHttp = true,
        )

        val result = WebDavClient().testConnection(settings)
        assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(listOf("PROPFIND", "PUT", "DELETE", "DELETE"), methods)
    }

    @Test
    fun optionOff_s3HttpLocalRefusedClearlyWithoutContactingServer() = runTest {
        val (port, methods) = startLocalHttpServer { _, _ -> 200 to "<ListBucketResult/>" }
        val settings = VaultSettings(
            storageMode = StorageMode.S3_COMPATIBLE,
            s3Endpoint = "http://127.0.0.1:$port",
            s3Bucket = "clouded-test",
            s3Region = "us-east-1",
            s3AccessKey = "minioadmin",
            s3SecretKey = "minioadmin",
            s3ForcePathStyle = true,
            allowInsecureLocalHttp = false,
        )

        val result = S3StorageClient().testConnection(settings)
        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue("Expected SecurityException, got $error", error is SecurityException)
        assertTrue(error?.message?.contains("HTTP non chiffré bloqué") == true)
        assertTrue(methods.isEmpty())
    }

    @Test
    fun optionOn_s3HttpLocalSucceedsAgainstLocalServer() = runTest {
        val (port, methods) = startLocalHttpServer { method, _ ->
            when (method) {
                "GET" -> 200 to """<ListBucketResult><IsTruncated>false</IsTruncated></ListBucketResult>"""
                "PUT" -> 200 to ""
                "DELETE" -> 204 to ""
                else -> 405 to ""
            }
        }
        val settings = VaultSettings(
            storageMode = StorageMode.S3_COMPATIBLE,
            s3Endpoint = "http://127.0.0.1:$port",
            s3Bucket = "clouded-test",
            s3Region = "us-east-1",
            s3AccessKey = "minioadmin",
            s3SecretKey = "minioadmin",
            s3ForcePathStyle = true,
            allowInsecureLocalHttp = true,
        )

        val result = S3StorageClient().testConnection(settings)
        assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(listOf("GET", "PUT", "DELETE", "DELETE"), methods)
    }

    @Test
    fun optionOn_cleartextRestrictedStrictlyToConfiguredHost() {
        val (port, methods) = startLocalHttpServer { _, _ -> 200 to "ok" }
        val client = TransportSecurity.applyClientPolicy(
            builder = OkHttpClient.Builder(),
            endpointScheme = "http",
            allowInsecureLocalHttp = true,
            allowedCleartextHosts = setOf("127.0.0.1"),
        ).build()

        // Configured local host passes
        client.newCall(Request.Builder().url("http://127.0.0.1:$port/ping").build()).execute().use {
            assertEquals(200, it.code)
        }
        assertEquals(1, methods.size)

        // Different LAN host is refused
        val otherLanError = runCatching {
            client.newCall(Request.Builder().url("http://192.168.1.99/dav").build()).execute()
        }.exceptionOrNull()
        assertTrue("Expected SecurityException for other LAN host, got $otherLanError", otherLanError is SecurityException)

        // Public host is refused
        val publicError = runCatching {
            client.newCall(Request.Builder().url("http://example.com/dav").build()).execute()
        }.exceptionOrNull()
        assertTrue("Expected SecurityException for public host, got $publicError", publicError is SecurityException)
    }

    @Test
    fun optionOn_webDavRedirectToDifferentLocalHostIsBlocked() = runTest {
        val hits = AtomicInteger(0)
        val httpServer = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        httpServer.createContext("/") { exchange ->
            hits.incrementAndGet()
            exchange.requestBody.use { it.readBytes() }
            exchange.responseHeaders.add("Location", "http://192.168.1.99/dav/")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        httpServer.start()
        server = httpServer

        val settings = VaultSettings(
            storageMode = StorageMode.WEBDAV,
            webDavUrl = "http://127.0.0.1:${httpServer.address.port}/dav",
            allowInsecureLocalHttp = true,
        )
        val result = WebDavClient().testConnection(settings)
        assertTrue(result.isFailure)
        assertTrue("Expected SecurityException, got ${result.exceptionOrNull()}", result.exceptionOrNull() is SecurityException)
        assertEquals(1, hits.get())
    }

    @Test
    fun s3VirtualHostCleartext_allowsOnlyExactBucketSubdomain() {
        val allowed = setOf("vault.nas.local")
        assertTrue(
            TransportSecurity.isCleartextAllowedForRequest(
                "http://vault.nas.local:9000/obj".toHttpUrl(),
                allowInsecureLocalHttp = true,
                allowedCleartextHosts = allowed,
            ),
        )
        assertFalse(
            TransportSecurity.isCleartextAllowedForRequest(
                "http://other.nas.local:9000/obj".toHttpUrl(),
                allowInsecureLocalHttp = true,
                allowedCleartextHosts = allowed,
            ),
        )
        assertFalse(
            TransportSecurity.isCleartextAllowedForRequest(
                "http://nas.local:9000/obj".toHttpUrl(),
                allowInsecureLocalHttp = true,
                allowedCleartextHosts = allowed,
            ),
        )
        assertFalse(
            TransportSecurity.isCleartextAllowedForRequest(
                "http://vault.example.com:9000/obj".toHttpUrl(),
                allowInsecureLocalHttp = true,
                allowedCleartextHosts = allowed,
            ),
        )
    }

    @Test
    fun httpsUnchanged_withOptionOffAndOn() {
        listOf(false, true).forEach { allowLocalHttp ->
            val parsed = TransportSecurity.validateEndpointUrl(
                rawUrl = "https://nas.local:5006/dav",
                allowInsecureLocalHttp = allowLocalHttp,
                label = "WebDAV",
            )
            assertEquals("https", parsed.scheme)

            val client = TransportSecurity.applyClientPolicy(
                builder = OkHttpClient.Builder(),
                endpointScheme = "https",
                allowInsecureLocalHttp = allowLocalHttp,
                allowedCleartextHosts = setOf("nas.local"),
            ).build()

            assertEquals(listOf(ConnectionSpec.MODERN_TLS), client.connectionSpecs)

            val cleartextError = runCatching {
                client.newCall(Request.Builder().url("http://nas.local/dav").build()).execute()
            }.exceptionOrNull()
            assertTrue(
                "HTTPS client must reject cleartext even when allowLocalHttp=$allowLocalHttp",
                cleartextError is SecurityException,
            )
        }

        // HTTP endpoint with option OFF keeps MODERN_TLS only and rejects cleartext at client level
        val httpOffClient = TransportSecurity.applyClientPolicy(
            builder = OkHttpClient.Builder(),
            endpointScheme = "http",
            allowInsecureLocalHttp = false,
            allowedCleartextHosts = setOf("127.0.0.1"),
        ).build()
        assertEquals(listOf(ConnectionSpec.MODERN_TLS), httpOffClient.connectionSpecs)
    }

    @Test
    fun insecureHttpWarning_explicitlyShowsPlaintextCredentialsAndContentWarning() {
        composeRule.setContent {
            MaterialTheme {
                InsecureHttpWarningSection(
                    urlValue = "http://192.168.1.50:8080/dav",
                    checked = false,
                    onCheckedChange = {},
                    tag = "test_allow_http_switch",
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("192.168.1.50", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("identifiants et le contenu transiteront en clair sur le réseau local", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("test_allow_http_switch").assertIsDisplayed()
    }
}
