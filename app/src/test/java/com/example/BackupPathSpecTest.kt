package com.example

import com.example.data.prefs.VaultSettings
import com.example.domain.BackupPathSpec
import com.example.ipc.IpcSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackupPathSpecTest {

    @Test
    fun `builds strict webdav remote path`() {
        val filename = BackupPathSpec.buildFileName(
            timestampSeconds = 1734098210L,
            appName = "My Notes App!",
            fallbackPackage = "com.exemple.notes",
            extension = ".tar.gz",
        )
        assertEquals("1734098210-my_notes_app.tar.gz", filename)

        val fullPath = BackupPathSpec.buildRemoteFilePath(
            vaultUser = "Alice",
            system = null,
            packageId = "com.exemple.notes",
            fileName = filename,
        )
        assertEquals("backup/alice/android/com.exemple.notes/1734098210-my_notes_app.tar.gz", fullPath)
    }

    @Test
    fun `rejects path traversal filenames and packages`() {
        assertFalse(BackupPathSpec.isSafeFileName("../secret.zip"))
        assertFalse(BackupPathSpec.isSafeFileName("sub/file.zip"))
        assertFalse(BackupPathSpec.isSafeFileName("..\\file.zip"))
        assertTrue(BackupPathSpec.isSafeFileName("1734098210-notes.zip"))

        assertTrue(BackupPathSpec.isValidPackageId("fr.galaxie.notes"))
        assertFalse(BackupPathSpec.isValidPackageId("../evil.app"))
        assertFalse(BackupPathSpec.isValidPackageId("no_dot_package"))
        assertEquals("", BackupPathSpec.sanitizePackageId("com.evil..app"))
        assertEquals("", BackupPathSpec.sanitizePackageId("com/evil"))
    }

    @Test
    fun `extracts unix timestamp prefix`() {
        assertEquals(1734098210L, BackupPathSpec.extractUnixTimestampPrefix("1734098210-notes.zip"))
        assertEquals(null, BackupPathSpec.extractUnixTimestampPrefix("notes.zip"))
    }

    @Test
    fun `ipc security sha256 and constant time checks`() {
        val hash = IpcSecurity.sha256String("clouded")
        assertEquals(64, hash.length)
        assertTrue(IpcSecurity.constantTimeEquals(hash, hash.uppercase()))
        assertFalse(IpcSecurity.constantTimeEquals(hash, IpcSecurity.sha256String("other")))
        assertEquals(hash, IpcSecurity.normalizeSha256(hash.uppercase().chunked(2).joinToString(":")))
        assertNull(IpcSecurity.normalizeSha256("invalid_hash"))

        val tmp = File.createTempFile("clouded_sha_test", ".bin")
        try {
            tmp.writeText("clouded", Charsets.UTF_8)
            assertEquals(hash, IpcSecurity.sha256File(tmp))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `sanitizes custom backup folder and builds paths`() {
        assertEquals("backup", BackupPathSpec.sanitizeBackupFolder(""))
        assertEquals("backup", BackupPathSpec.sanitizeBackupFolder("   /  / "))
        assertEquals("Clouded/Mobile", BackupPathSpec.sanitizeBackupFolder("/Clouded/Mobile/"))
        assertEquals("Sauvegardes", BackupPathSpec.sanitizeBackupFolder("../Sauvegardes/.."))
        assertEquals(listOf("Clouded", "Mobile"), BackupPathSpec.backupFolderSegments("Clouded/Mobile"))

        val customPath = BackupPathSpec.buildRemoteFilePath(
            vaultUser = "Alice",
            system = "android",
            packageId = "com.exemple.notes",
            fileName = "1734098210-notes.zip",
            rootFolder = "Clouded/Mobile",
        )
        assertEquals("Clouded/Mobile/alice/android/com.exemple.notes/1734098210-notes.zip", customPath)
        assertEquals(
            listOf("Clouded", "Mobile", "alice", "android", "com.exemple.notes"),
            BackupPathSpec.extractParentFolderSegments(customPath),
        )
    }

    @Test
    fun `normalizes nextcloud and owncloud dav endpoints`() {
        assertEquals(
            "https://cloud.exemple.fr/remote.php/dav/files/alice%40mail.fr",
            VaultSettings.buildCloudDavUrl("https://cloud.exemple.fr/", "alice@mail.fr"),
        )
        assertEquals(
            "https://cloud.exemple.fr/remote.php/dav/files/bob",
            VaultSettings.buildCloudDavUrl("https://cloud.exemple.fr/remote.php/dav/files/bob/", "bob"),
        )
        assertEquals(
            "https://cloud.exemple.fr/remote.php/webdav",
            VaultSettings.buildCloudDavUrl("https://cloud.exemple.fr/remote.php/webdav/", "bob"),
        )
    }
}
