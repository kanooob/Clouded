package com.example

import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.domain.BackupPathSpec
import com.example.worker.TransferErrorClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class Lot4SyncReliabilityTest {

    @Test
    fun errorClassifierNeverRetriesAuthOrSecurityErrors() {
        val fatalMessages = listOf(
            "Échec PUT temporaire (401 Unauthorized)",
            "Échec S3 (403 Forbidden) : AccessDenied",
            "InvalidAccessKeyId",
            "STATUS_LOGON_FAILURE",
            "HTTP non chiffré bloqué pour WebDAV",
            "Quota dépassé pour Notes",
            "Vérification d'intégrité SHA-256 échouée",
            "La destination configurée a changé depuis le dépôt",
        )
        fatalMessages.forEach { msg ->
            val decision = TransferErrorClassifier.classify(null, msg, attemptCount = 0)
            assertFalse("Expected NO retry for: $msg", decision.shouldRetry)
        }

        val secDecision = TransferErrorClassifier.classify(
            SecurityException("blocked"),
            "blocked",
            attemptCount = 0,
        )
        assertFalse(secDecision.shouldRetry)
    }

    @Test
    fun errorClassifierUsesLongRetriesForNetworkErrors() {
        val timeout = TransferErrorClassifier.classify(
            SocketTimeoutException("Read timed out"),
            "timeout",
            attemptCount = 3,
        )
        assertTrue(timeout.shouldRetry)
        assertEquals(TransferErrorClassifier.Category.NETWORK_TRANSIENT, timeout.category)
        assertTrue(timeout.backoffSeconds >= 60L)
        assertEquals(6, timeout.maxAttempts)

        val dns = TransferErrorClassifier.classify(
            UnknownHostException("nas.example.org"),
            "unable to resolve host",
            attemptCount = 5,
        )
        assertTrue(dns.shouldRetry)

        val exhausted = TransferErrorClassifier.classify(
            UnknownHostException("nas.example.org"),
            "unable to resolve host",
            attemptCount = 6,
        )
        assertFalse(exhausted.shouldRetry)
    }

    @Test
    fun multiDeviceFileNamesAreCollisionFreeAndParseDeviceShortId() {
        val ts = 1_760_000_000_123L
        val f1 = BackupPathSpec.buildFileName(
            timestampSeconds = ts,
            appName = "Notes",
            fallbackPackage = "fr.test.notes",
            extension = "zip",
            deviceShortId = "a1b2c3d4-9999",
            uniqueSuffix = "11aa",
        )
        val f2 = BackupPathSpec.buildFileName(
            timestampSeconds = ts,
            appName = "Notes",
            fallbackPackage = "fr.test.notes",
            extension = "zip",
            deviceShortId = "a1b2c3d4-9999",
            uniqueSuffix = "22bb",
        )
        val otherDevice = BackupPathSpec.buildFileName(
            timestampSeconds = ts,
            appName = "Notes",
            fallbackPackage = "fr.test.notes",
            extension = "zip",
            deviceShortId = "ffeeddcc-0000",
            uniqueSuffix = "11aa",
        )

        assertNotEquals(f1, f2)
        assertNotEquals(f1, otherDevice)
        assertEquals("a1b2c3d4", BackupPathSpec.extractDeviceShortId(f1))
        assertEquals("ffeeddcc", BackupPathSpec.extractDeviceShortId(otherDevice))
        assertEquals(ts, BackupPathSpec.extractTimestampMillis(f1))

        // Legacy 10-digit seconds filename still supported
        val legacy = "1700000000-notes.zip"
        assertNull(BackupPathSpec.extractDeviceShortId(legacy))
        assertEquals(1_700_000_000_000L, BackupPathSpec.extractTimestampMillis(legacy))
        assertTrue(BackupPathSpec.extractTimestampMillis(f1) > BackupPathSpec.extractTimestampMillis(legacy))
    }

    @Test
    fun destinationFingerprintChangesWhenServerOrFolderChanges() {
        val base = VaultSettings(
            storageMode = StorageMode.WEBDAV,
            webDavUrl = "https://nas1.example.org/dav",
            backupFolder = "backup",
        )
        val sameNormalized = base.copy(webDavUrl = "https://NAS1.example.org/dav/")
        val otherServer = base.copy(webDavUrl = "https://nas2.example.org/dav")
        val otherMode = base.copy(storageMode = StorageMode.S3_COMPATIBLE, s3Endpoint = "https://s3.example.org", s3Bucket = "b")
        val otherFolder = base.copy(backupFolder = "archive")

        assertEquals(base.destinationFingerprint(), sameNormalized.destinationFingerprint())
        assertNotEquals(base.destinationFingerprint(), otherServer.destinationFingerprint())
        assertNotEquals(base.destinationFingerprint(), otherMode.destinationFingerprint())
        assertNotEquals(base.destinationFingerprint(), otherFolder.destinationFingerprint())
    }
}
