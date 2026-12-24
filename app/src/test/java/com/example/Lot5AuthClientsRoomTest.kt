package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DatabaseMigrations
import com.example.data.remote.S3StorageClient
import com.example.data.remote.WebDavClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Lot5AuthClientsRoomTest {

    @Test
    fun roomMigration_3_to_4_to_5_preservesExistingDataAndSetsDefaults() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "lot5_migration_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS backup_records (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                direction TEXT NOT NULL,
                                status TEXT NOT NULL,
                                fileName TEXT NOT NULL,
                                callingPackage TEXT NOT NULL,
                                appName TEXT NOT NULL,
                                systemName TEXT NOT NULL,
                                vaultUser TEXT NOT NULL,
                                remotePath TEXT NOT NULL,
                                localPath TEXT,
                                fileSizeBytes INTEGER NOT NULL,
                                timestampSeconds INTEGER NOT NULL,
                                sha256 TEXT,
                                errorMessage TEXT,
                                updatedAtMillis INTEGER NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS app_policies (
                                packageName TEXT NOT NULL PRIMARY KEY,
                                appLabel TEXT NOT NULL,
                                status TEXT NOT NULL,
                                signingCertSha256 TEXT,
                                lastInteractionMillis INTEGER NOT NULL,
                                scheduleFrequency TEXT NOT NULL,
                                lastRequestAtMillis INTEGER,
                                lastAutoBackupAtMillis INTEGER,
                                lastRequestStatus TEXT,
                                securityAlertMessage TEXT,
                                pendingRequestTokenHash TEXT,
                                pendingRequestExpiresAtMillis INTEGER NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO backup_records (
                                direction, status, fileName, callingPackage, appName, systemName,
                                vaultUser, remotePath, localPath, fileSizeBytes, timestampSeconds,
                                sha256, errorMessage, updatedAtMillis
                            ) VALUES (
                                'UPLOAD', 'SYNCED', '1700000000-demo.zip', 'fr.example.demo', 'Demo', 'android',
                                'alice', 'backup/alice/android/fr.example.demo/1700000000-demo.zip', NULL, 2048, 1700000000,
                                'abc123', NULL, 1700000000000
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO app_policies (
                                packageName, appLabel, status, signingCertSha256, lastInteractionMillis,
                                scheduleFrequency, pendingRequestExpiresAtMillis
                            ) VALUES (
                                'fr.example.demo', 'Demo', 'ALLOWED', 'deadbeef', 1700000000000,
                                'DAILY', 0
                            )
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )

        val db = helper.writableDatabase
        DatabaseMigrations.MIGRATION_3_4.migrate(db)
        DatabaseMigrations.MIGRATION_4_5.migrate(db)

        db.query("SELECT fileName, deviceId, destinationMode, isEncrypted FROM backup_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("1700000000-demo.zip", cursor.getString(0))
            assertEquals("", cursor.getString(1))
            assertEquals("", cursor.getString(2))
            assertEquals(0, cursor.getInt(3))
        }

        db.query(
            "SELECT packageName, appLabel, maxQuotaBytes, allowDeposit, allowRestore, allowSchedule FROM app_policies",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("fr.example.demo", cursor.getString(0))
            assertEquals("Demo", cursor.getString(1))
            assertEquals(0L, cursor.getLong(2))
            assertEquals(1, cursor.getInt(3))
            assertEquals(1, cursor.getInt(4))
            assertEquals(1, cursor.getInt(5))
        }

        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun s3ParseErrorXml_extractsCodeAndMessage() {
        val client = S3StorageClient()
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Error>
                <Code>AccessDenied</Code>
                <Message>Access Denied to bucket</Message>
                <RequestId>REQ123</RequestId>
            </Error>
        """.trimIndent()
        assertEquals("AccessDenied — Access Denied to bucket", client.parseErrorXml(xml))
        assertNull(client.parseErrorXml("<html><body>502</body></html>"))
        assertNull(client.parseErrorXml(""))
    }

    @Test
    fun s3ParseListObjectsXml_readsPaginationTokens() {
        val client = S3StorageClient()
        val xml = """
            <ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
                <IsTruncated>true</IsTruncated>
                <NextContinuationToken>TOKEN_PAGE_2</NextContinuationToken>
                <Contents>
                    <Key>backup/alice/file1.zip</Key>
                    <Size>42</Size>
                </Contents>
                <CommonPrefixes>
                    <Prefix>backup/alice/app1/</Prefix>
                </CommonPrefixes>
            </ListBucketResult>
        """.trimIndent()
        val page = client.parseListObjectsXml(xml, "backup/alice/")
        assertTrue(page.isTruncated)
        assertEquals("TOKEN_PAGE_2", page.nextContinuationToken)
        assertEquals(listOf("app1"), page.folders)
        assertEquals(1, page.files.size)
        assertEquals("file1.zip", page.files.first().name)
    }

    @Test
    fun webDavRedirectPolicy_allowsUpgradeAndBlocksDowngrade() {
        val httpUrl = "http://nas.local/dav/".toHttpUrl()
        val httpsUrl = "https://nas.local/dav/".toHttpUrl()

        val upgraded = WebDavClient.resolveSafeRedirectUrl(httpUrl, "https://nas.local/dav/")
        assertNotNull(upgraded)
        assertEquals("https", upgraded!!.scheme)
        assertTrue(WebDavClient.shouldKeepAuthorization(httpUrl, upgraded))

        val crossHost = WebDavClient.resolveSafeRedirectUrl(httpsUrl, "https://cdn.other.example/dav/")
        assertNotNull(crossHost)
        assertFalse(WebDavClient.shouldKeepAuthorization(httpsUrl, crossHost!!))

        var downgradeBlocked = false
        try {
            WebDavClient.resolveSafeRedirectUrl(httpsUrl, "http://nas.local/dav/")
        } catch (_: SecurityException) {
            downgradeBlocked = true
        }
        assertTrue(downgradeBlocked)
    }
}
