package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Clouded", appName)
  }

  @Test
  fun `parse propfind xml extracts files and directories excluding self`() {
    val xml = """
      <?xml version="1.0" encoding="utf-8"?>
      <D:multistatus xmlns:D="DAV:">
        <D:response>
          <D:href>/dav/backup/alice/android/com.example.notes/</D:href>
          <D:propstat>
            <D:prop>
              <D:resourcetype><D:collection/></D:resourcetype>
            </D:prop>
          </D:propstat>
        </D:response>
        <D:response>
          <D:href>/dav/backup/alice/android/com.example.notes/1734098210-notes.zip</D:href>
          <D:propstat>
            <D:prop>
              <D:displayname>1734098210-notes.zip</D:displayname>
              <D:getcontentlength>4096</D:getcontentlength>
              <D:resourcetype/>
            </D:prop>
          </D:propstat>
        </D:response>
      </D:multistatus>
    """.trimIndent()

    val client = com.example.data.remote.WebDavClient()
    val parsed = client.parsePropfindXml(xml, "/dav/backup/alice/android/com.example.notes")
    assertEquals(1, parsed.size)
    assertEquals("1734098210-notes.zip", parsed.first().name)
    assertEquals(4096L, parsed.first().sizeBytes)
    assertEquals(false, parsed.first().isDirectory)
  }

  @Test
  fun `parse s3 list objects xml extracts folders and files`() {
    val xml = """
      <?xml version="1.0" encoding="UTF-8"?>
      <ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
        <CommonPrefixes>
          <Prefix>backup/alice/android/com.example.notes/</Prefix>
        </CommonPrefixes>
        <Contents>
          <Key>backup/alice/android/1734098210-notes.zip</Key>
          <LastModified>2026-12-19T06:00:00.000Z</LastModified>
          <Size>2048</Size>
        </Contents>
      </ListBucketResult>
    """.trimIndent()

    val client = com.example.data.remote.S3StorageClient()
    val parsed = client.parseListObjectsXml(xml, "backup/alice/android/")
    assertEquals(listOf("com.example.notes"), parsed.folders)
    assertEquals(1, parsed.files.size)
    assertEquals("1734098210-notes.zip", parsed.files.first().name)
    assertEquals(2048L, parsed.files.first().sizeBytes)
  }

  @Test
  fun `json export excludes passwords secret keys and ipc tokens`() {
    val settings = com.example.data.prefs.VaultSettings(
      vaultUser = "alice",
      storageMode = com.example.data.prefs.StorageMode.S3_COMPATIBLE,
      webDavUrl = "https://nas.example.com/dav",
      username = "alice_dav",
      password = "SUPER_SECRET_DAV_PASSWORD",
      s3Endpoint = "https://s3.example.com",
      s3Bucket = "clouded-vault",
      s3Region = "eu-west-3",
      s3AccessKey = "AKIA_SECRET_KEY",
      s3SecretKey = "ULTRA_SECRET_S3_KEY",
    )
    val record = com.example.data.local.BackupRecord(
      id = 1L,
      direction = com.example.data.local.TransferDirection.UPLOAD,
      status = com.example.data.local.TransferStatus.SYNCED,
      fileName = "1734098210-notes.zip",
      callingPackage = "com.example.notes",
      appName = "Notes",
      systemName = "android",
      vaultUser = "alice",
      remotePath = "backup/alice/android/com.example.notes/1734098210-notes.zip",
      localPath = null,
      fileSizeBytes = 4096L,
      timestampSeconds = 1734098210L,
      sha256 = "abcdef1234567890",
    )
    val policy = com.example.data.local.AppPolicyEntity(
      packageName = "com.example.notes",
      appLabel = "Notes",
      status = com.example.data.local.AppApprovalStatus.ALLOWED,
      pendingRequestTokenHash = "SECRET_TOKEN_HASH",
    )

    val json = com.example.data.export.JsonExportManager.buildExportJson(
      settings = settings,
      transfers = listOf(record),
      policies = listOf(policy),
    )

    org.junit.Assert.assertTrue(json.contains("clouded_export"))
    org.junit.Assert.assertTrue(json.contains("1734098210-notes.zip"))
    org.junit.Assert.assertTrue(json.contains("clouded-vault"))
    org.junit.Assert.assertFalse(json.contains("SUPER_SECRET_DAV_PASSWORD"))
    org.junit.Assert.assertFalse(json.contains("AKIA_SECRET_KEY"))
    org.junit.Assert.assertFalse(json.contains("ULTRA_SECRET_S3_KEY"))
    org.junit.Assert.assertFalse(json.contains("SECRET_TOKEN_HASH"))
  }

  @Test
  fun `json export round trip preserves default frequency and retention`() {
    val settings = com.example.data.prefs.VaultSettings(
      vaultUser = "bob",
      storageMode = com.example.data.prefs.StorageMode.LOCAL,
      defaultScheduleFrequency = com.example.data.local.BackupScheduleFrequency.WEEKLY,
      maxBackupsPerApp = 5,
    )
    val json = com.example.data.export.JsonExportManager.buildExportJson(
      settings = settings,
      transfers = emptyList(),
      policies = emptyList(),
    )
    val parsed = com.example.data.export.JsonExportManager.parseExportJson(json).getOrThrow()
    assertEquals("bob", parsed.vaultUser)
    assertEquals("WEEKLY", parsed.storageSummary.defaultScheduleFrequency)
    assertEquals(5, parsed.storageSummary.maxBackupsPerApp)
  }

  @Test
  fun `integration prompt includes github releases download link`() {
    val prompt = com.example.ui.screens.CloudedIntegrationPrompt.build("fr.galaxie.clouded")
    org.junit.Assert.assertTrue(
      prompt.contains("https://github.com/kanooob/Clouded/releases"),
    )
  }
}
