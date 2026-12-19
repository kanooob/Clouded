package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class Converters {
    @TypeConverter
    fun fromDirection(value: TransferDirection): String = value.name

    @TypeConverter
    fun toDirection(value: String): TransferDirection = TransferDirection.valueOf(value)

    @TypeConverter
    fun fromStatus(value: TransferStatus): String = value.name

    @TypeConverter
    fun toStatus(value: String): TransferStatus = TransferStatus.valueOf(value)

    @TypeConverter
    fun fromApproval(value: AppApprovalStatus): String = value.name

    @TypeConverter
    fun toApproval(value: String): AppApprovalStatus = AppApprovalStatus.valueOf(value)

    @TypeConverter
    fun fromScheduleFrequency(value: BackupScheduleFrequency): String = value.name

    @TypeConverter
    fun toScheduleFrequency(value: String): BackupScheduleFrequency =
        runCatching { BackupScheduleFrequency.valueOf(value) }
            .getOrDefault(BackupScheduleFrequency.MANUAL)
}

@Database(
    entities = [BackupRecord::class, AppPolicyEntity::class],
    version = 3,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun backupDao(): BackupDao
    abstract fun appPolicyDao(): AppPolicyDao

    companion object {
        fun build(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "clouded_vault.db",
            )
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
    }
}
