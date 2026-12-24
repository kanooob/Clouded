package com.example.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migrations Room explicites (sans fallback destructif).
 */
object DatabaseMigrations {

    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE backup_records ADD COLUMN deviceId TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE backup_records ADD COLUMN deviceName TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE backup_records ADD COLUMN destinationMode TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE backup_records ADD COLUMN destinationFingerprint TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE backup_records ADD COLUMN storedSha256 TEXT")
            db.execSQL("ALTER TABLE backup_records ADD COLUMN isEncrypted INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE app_policies ADD COLUMN maxQuotaBytes INTEGER NOT NULL DEFAULT 0")
        }
    }

    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE app_policies ADD COLUMN allowDeposit INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE app_policies ADD COLUMN allowRestore INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE app_policies ADD COLUMN allowSchedule INTEGER NOT NULL DEFAULT 1")
        }
    }

    val ALL: Array<Migration> = arrayOf(
        MIGRATION_3_4,
        MIGRATION_4_5,
    )
}
