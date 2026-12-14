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
}
