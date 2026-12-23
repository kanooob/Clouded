package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.LocalVaultStorage
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.domain.BackupManifest
import com.example.domain.BackupManifestValidationException
import com.example.domain.BackupPathSpec
import com.example.ipc.IpcSecurity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Lot2IntegrityAtomicityTest {

    @Test
    fun `manifest json round trip and verification checks`() {
        val plainSha = IpcSecurity.sha256String("plaintext-backup")
        val storedSha = IpcSecurity.sha256String("encrypted-backup")
        val manifest = BackupManifest(
            fileName = "1734098210-notes.zip.cldenc",
            packageId = "com.example.notes",
            systemName = "android",
            vaultUser = "alice",
            deviceId = "dev-1234",
            deviceName = "Pixel 9",
            timestampMillis = 1734098210_000L,
            timestampSeconds = 1734098210L,
            storedSizeBytes = 2048L,
            storedSha256 = storedSha,
            plaintextSha256 = plainSha,
            encrypted = true,
            encryptionFormatVersion = 1,
        )

        val json = manifest.toJson()
        val parsed = BackupManifest.fromJson(json).getOrThrow()
        assertEquals(manifest.fileName, parsed.fileName)
        assertEquals(manifest.storedSha256, parsed.storedSha256)
        assertEquals(manifest.plaintextSha256, parsed.plaintextSha256)
        assertTrue(parsed.encrypted)

        parsed.verifyStored(2048L, storedSha)
        parsed.verifyPlaintext(plainSha)

        val sizeFailed = runCatching { parsed.verifyStored(2047L, storedSha) }.exceptionOrNull()
        assertTrue(sizeFailed is BackupManifestValidationException)

        val shaFailed = runCatching { parsed.verifyStored(2048L, plainSha) }.exceptionOrNull()
        assertTrue(shaFailed is BackupManifestValidationException)

        val plainFailed = runCatching { parsed.verifyPlaintext(storedSha) }.exceptionOrNull()
        assertTrue(plainFailed is BackupManifestValidationException)
    }

    @Test
    fun `manifest rejects unsupported schema version and unsafe filename`() {
        val sha = IpcSecurity.sha256String("data")
        val badVersion = """
            {"schemaVersion":99,"fileName":"123-a.zip","packageId":"com.a.b","systemName":"android","vaultUser":"alice","timestampMillis":1,"timestampSeconds":1,"storedSizeBytes":10,"storedSha256":"$sha","plaintextSha256":"$sha"}
        """.trimIndent()
        assertTrue(BackupManifest.fromJson(badVersion).isFailure)

        val badFile = """
            {"schemaVersion":1,"fileName":"../evil.zip","packageId":"com.a.b","systemName":"android","vaultUser":"alice","timestampMillis":1,"timestampSeconds":1,"storedSizeBytes":10,"storedSha256":"$sha","plaintextSha256":"$sha"}
        """.trimIndent()
        assertTrue(BackupManifest.fromJson(badFile).isFailure)
    }

    @Test
    fun `backup path spec filters temp, sidecar, and manifest files`() {
        assertTrue(BackupPathSpec.isSidecarFile("123-notes.zip.sha256"))
        assertTrue(BackupPathSpec.isSidecarFile("123-notes.zip.manifest.json"))
        assertTrue(BackupPathSpec.isSidecarFile(".123-notes.zip.abcd1234.part"))
        assertTrue(BackupPathSpec.isTempFile("backup.tmp"))
        assertFalse(BackupPathSpec.isSidecarFile("123-notes.zip"))
        assertFalse(BackupPathSpec.isSidecarFile("123-notes.zip.cldenc"))

        val tempName = BackupPathSpec.tempUploadName("123-notes.zip", "abc12345")
        assertTrue(tempName.startsWith(".123-notes.zip."))
        assertTrue(tempName.endsWith(".part"))
        assertTrue(BackupPathSpec.isTempFile(tempName))
    }

    @Test
    fun `local vault storage saves backup and manifest atomically and detects corruption`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempRoot = File(context.cacheDir, "lot2_vault_test_${System.nanoTime()}").apply { mkdirs() }
        val storage = LocalVaultStorage(context, baseInternalDir = tempRoot)
        val settings = VaultSettings(vaultUser = "alice", storageMode = StorageMode.LOCAL)
        val source = File.createTempFile("lot2_src", ".zip")
        try {
            val content = "Contenu test intégrité atomique Clouded!".toByteArray()
            source.writeBytes(content)
            val expectedSha = IpcSecurity.sha256File(source)
            val fileName = "1734098210-notes.zip"

            storage.saveBackup(settings, "alice", "android", "com.example.notes", fileName, source).getOrThrow()

            val manifest = BackupManifest(
                fileName = fileName,
                packageId = "com.example.notes",
                systemName = "android",
                vaultUser = "alice",
                timestampMillis = 1734098210_000L,
                timestampSeconds = 1734098210L,
                storedSizeBytes = content.size.toLong(),
                storedSha256 = expectedSha,
                plaintextSha256 = expectedSha,
            )
            storage.saveManifestJson(settings, "alice", "android", "com.example.notes", fileName, manifest.toJson()).getOrThrow()

            val (actualSize, actualSha) = storage.computeStoredFileStats(
                settings, "alice", "android", "com.example.notes", fileName,
            ).getOrThrow()
            manifest.verifyStored(actualSize, actualSha)

            val listed = storage.listBackups(settings, "alice", "android", "com.example.notes").getOrThrow()
            assertEquals(1, listed.size)
            assertEquals(fileName, listed.first().name)

            val readBack = storage.readManifestJson(settings, "alice", "android", "com.example.notes", fileName).getOrThrow()
            assertEquals(expectedSha, BackupManifest.fromJson(readBack!!).getOrThrow().storedSha256)

            // Deleting backup removes manifest too
            storage.deleteBackup(settings, "alice", "android", "com.example.notes", fileName).getOrThrow()
            assertNull(storage.readManifestJson(settings, "alice", "android", "com.example.notes", fileName).getOrThrow())
        } finally {
            source.delete()
            tempRoot.deleteRecursively()
        }
    }
}
