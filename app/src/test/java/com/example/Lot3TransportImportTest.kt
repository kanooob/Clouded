package com.example

import com.example.data.export.JsonExportManager
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupScheduleFrequency
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.data.remote.TransportSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class Lot3TransportImportTest {

    @Test
    fun httpsUrlsAreAlwaysAccepted() {
        val publicUrl = TransportSecurity.validateEndpointUrl(
            rawUrl = "https://cloud.example.org/dav",
            allowInsecureLocalHttp = false,
            label = "WebDAV",
        )
        assertEquals("https", publicUrl.scheme)

        val localUrl = TransportSecurity.validateEndpointUrl(
            rawUrl = "https://192.168.1.50:5006/dav",
            allowInsecureLocalHttp = false,
            label = "WebDAV",
        )
        assertEquals("https", localUrl.scheme)
    }

    @Test(expected = SecurityException::class)
    fun httpLocalRejectedWhenOptInDisabled() {
        TransportSecurity.validateEndpointUrl(
            rawUrl = "http://192.168.1.50/dav",
            allowInsecureLocalHttp = false,
            label = "WebDAV",
        )
    }

    @Test
    fun httpLocalAllowedWhenOptInEnabled() {
        val privateUrls = listOf(
            "http://192.168.1.50:8080/dav",
            "http://10.0.0.4/s3",
            "http://172.16.5.9/dav",
            "http://172.31.255.1/dav",
            "http://127.0.0.1:9000",
            "http://localhost:9000",
            "http://nas.local/dav",
            "http://files.lan/dav",
            "http://backup.home.arpa/dav",
        )
        privateUrls.forEach { url ->
            val parsed = TransportSecurity.validateEndpointUrl(
                rawUrl = url,
                allowInsecureLocalHttp = true,
                label = "Test",
            )
            assertEquals("http", parsed.scheme)
        }
    }

    @Test
    fun httpPublicAlwaysRejectedEvenWithOptIn() {
        val publicHttpUrls = listOf(
            "http://example.com/dav",
            "http://8.8.8.8/s3",
            "http://172.32.0.1/dav",
            "http://192.169.0.1/dav",
        )
        publicHttpUrls.forEach { url ->
            val threw = try {
                TransportSecurity.validateEndpointUrl(
                    rawUrl = url,
                    allowInsecureLocalHttp = true,
                    label = "Test",
                )
                false
            } catch (_: SecurityException) {
                true
            }
            assertTrue("Expected SecurityException for $url", threw)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun jsonImportStreamRejectsOversizedPayload() {
        val data = ByteArray(1024) { 'a'.code.toByte() }
        JsonExportManager.readJsonWithLimit(
            inputStream = ByteArrayInputStream(data),
            maxBytes = 512L,
        )
    }

    @Test
    fun jsonImportValidatesSchemaVersionAndFields() {
        val settings = VaultSettings(
            vaultUser = "alice",
            storageMode = StorageMode.WEBDAV,
            webDavUrl = "https://nas.example.org/dav",
            autoApproveNewApps = true,
        )
        val policy = AppPolicyEntity(
            packageName = "fr.test.notes",
            appLabel = "Notes",
            status = AppApprovalStatus.ALLOWED,
            signingCertSha256 = "abcdef123456",
            scheduleFrequency = BackupScheduleFrequency.DAILY,
        )
        val validJson = JsonExportManager.buildExportJson(
            settings = settings,
            transfers = emptyList(),
            policies = listOf(policy),
        )
        val parsed = JsonExportManager.parseExportJson(validJson).getOrThrow()
        assertEquals("alice", parsed.vaultUser)
        assertTrue(parsed.storageSummary.autoApproveNewApps)
        assertEquals(1, parsed.appPolicies.size)
        assertEquals("ALLOWED", parsed.appPolicies.first().status)

        val futureSchema = validJson.replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")
        assertTrue(JsonExportManager.parseExportJson(futureSchema).isFailure)

        val zeroSchema = validJson.replace("\"schemaVersion\": 1", "\"schemaVersion\": 0")
        assertTrue(JsonExportManager.parseExportJson(zeroSchema).isFailure)

        val badMode = validJson.replace("\"activeMode\": \"WEBDAV\"", "\"activeMode\": \"FTP_FAKE\"")
        assertTrue(JsonExportManager.parseExportJson(badMode).isFailure)

        val blankUser = validJson.replace("\"vaultUser\": \"alice\"", "\"vaultUser\": \"   \"")
        assertTrue(JsonExportManager.parseExportJson(blankUser).isFailure)

        assertFalse(JsonExportManager.parseExportJson("""{"format":"other","schemaVersion":1}""").isSuccess)
    }
}
