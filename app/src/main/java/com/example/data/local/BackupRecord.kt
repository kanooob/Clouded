package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class TransferDirection {
    UPLOAD,
    DOWNLOAD,
}

enum class TransferStatus {
    PENDING,
    IN_PROGRESS,
    SYNCED,
    ERROR,
}

@Entity(tableName = "backup_records")
data class BackupRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val direction: TransferDirection,
    val status: TransferStatus,
    val fileName: String,
    val callingPackage: String,
    val appName: String,
    val systemName: String,
    val vaultUser: String,
    val remotePath: String,
    val localPath: String?,
    val fileSizeBytes: Long,
    val timestampSeconds: Long,
    val sha256: String? = null,
    val errorMessage: String? = null,
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val deviceId: String = "",
    val deviceName: String = "",
    val destinationMode: String = "",
    val destinationFingerprint: String = "",
    val storedSha256: String? = null,
    val isEncrypted: Boolean = false,
)
