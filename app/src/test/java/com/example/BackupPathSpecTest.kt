package com.example

import com.example.domain.BackupPathSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `rejects path traversal filenames`() {
        assertFalse(BackupPathSpec.isSafeFileName("../secret.zip"))
        assertFalse(BackupPathSpec.isSafeFileName("sub/file.zip"))
        assertFalse(BackupPathSpec.isSafeFileName("..\\file.zip"))
        assertTrue(BackupPathSpec.isSafeFileName("1734098210-notes.zip"))
    }

    @Test
    fun `extracts unix timestamp prefix`() {
        assertEquals(1734098210L, BackupPathSpec.extractUnixTimestampPrefix("1734098210-notes.zip"))
        assertEquals(null, BackupPathSpec.extractUnixTimestampPrefix("notes.zip"))
    }
}
