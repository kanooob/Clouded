package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BackupDao {

    @Query("SELECT * FROM backup_records ORDER BY timestampSeconds DESC, id DESC")
    fun observeAllRecords(): Flow<List<BackupRecord>>

    @Query("SELECT * FROM backup_records ORDER BY timestampSeconds DESC, id DESC")
    suspend fun getAllRecords(): List<BackupRecord>

    @Query("SELECT * FROM backup_records WHERE status = :status ORDER BY timestampSeconds DESC, id DESC")
    suspend fun getRecordsByStatus(status: TransferStatus): List<BackupRecord>

    @Query("SELECT * FROM backup_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): BackupRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: BackupRecord): Long

    @Query(
        "UPDATE backup_records SET status = :status, errorMessage = :errorMessage, " +
            "localPath = :localPath, updatedAtMillis = :updatedAtMillis WHERE id = :id"
    )
    suspend fun updateTransferState(
        id: Long,
        status: TransferStatus,
        errorMessage: String?,
        localPath: String?,
        updatedAtMillis: Long = System.currentTimeMillis(),
    )

    @Query("DELETE FROM backup_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM backup_records WHERE callingPackage = :packageName ORDER BY timestampSeconds DESC, id DESC")
    suspend fun getRecordsForPackage(packageName: String): List<BackupRecord>

    @Query("DELETE FROM backup_records WHERE callingPackage = :packageName AND fileName = :fileName")
    suspend fun deleteByPackageAndFileName(packageName: String, fileName: String)

    @Query("DELETE FROM backup_records WHERE status = :status")
    suspend fun deleteByStatus(status: TransferStatus)

    @Query("UPDATE backup_records SET vaultUser = :vaultUser, remotePath = :remotePath, updatedAtMillis = :updatedAtMillis WHERE id = :id")
    suspend fun updateVaultUserAndRemotePath(
        id: Long,
        vaultUser: String,
        remotePath: String,
        updatedAtMillis: Long = System.currentTimeMillis(),
    )
}
