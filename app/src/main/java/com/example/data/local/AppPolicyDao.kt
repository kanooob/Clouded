package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AppPolicyDao {

    @Query("SELECT * FROM app_policies ORDER BY lastInteractionMillis DESC")
    fun observeAll(): Flow<List<AppPolicyEntity>>

    @Query("SELECT * FROM app_policies WHERE packageName = :packageName LIMIT 1")
    suspend fun getByPackage(packageName: String): AppPolicyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(policy: AppPolicyEntity)

    @Query(
        "UPDATE app_policies SET status = :status, signingCertSha256 = COALESCE(:certSha256, signingCertSha256), " +
            "securityAlertMessage = NULL, lastInteractionMillis = :timestamp " +
            "WHERE packageName = :packageName"
    )
    suspend fun updateStatusAndCert(
        packageName: String,
        status: AppApprovalStatus,
        certSha256: String?,
        timestamp: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE app_policies SET securityAlertMessage = :alert, lastRequestStatus = :statusText, " +
            "pendingRequestTokenHash = NULL, pendingRequestExpiresAtMillis = 0, " +
            "lastInteractionMillis = :timestamp " +
            "WHERE packageName = :packageName"
    )
    suspend fun recordSecurityAlert(
        packageName: String,
        alert: String,
        statusText: String,
        timestamp: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE app_policies SET scheduleFrequency = :frequency, lastInteractionMillis = :timestamp " +
            "WHERE packageName = :packageName"
    )
    suspend fun updateScheduleFrequency(
        packageName: String,
        frequency: BackupScheduleFrequency,
        timestamp: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE app_policies SET allowDeposit = :allowDeposit, " +
            "allowRestore = :allowRestore, allowSchedule = :allowSchedule, " +
            "lastInteractionMillis = :timestamp " +
            "WHERE packageName = :packageName"
    )
    suspend fun updateScopes(
        packageName: String,
        allowDeposit: Boolean,
        allowRestore: Boolean,
        allowSchedule: Boolean,
        timestamp: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE app_policies SET pendingRequestTokenHash = :tokenHash, " +
            "pendingRequestExpiresAtMillis = :expiresAtMillis, " +
            "lastRequestAtMillis = :requestedAtMillis, lastRequestStatus = :statusText " +
            "WHERE packageName = :packageName"
    )
    suspend fun recordBackupRequest(
        packageName: String,
        tokenHash: String?,
        expiresAtMillis: Long,
        requestedAtMillis: Long,
        statusText: String,
    )

    /**
     * Consommation atomique à usage unique d'un jeton de demande haché SHA-256.
     * Retourne 1 uniquement si la ligne est ALLOWED, non expirée et correspond exactement au hash.
     */
    @Query(
        "UPDATE app_policies SET pendingRequestTokenHash = NULL, pendingRequestExpiresAtMillis = 0, " +
            "lastRequestStatus = :statusText, lastInteractionMillis = :now " +
            "WHERE packageName = :packageName " +
            "AND status = :allowedStatus " +
            "AND pendingRequestTokenHash = :tokenHash " +
            "AND pendingRequestExpiresAtMillis > :now"
    )
    suspend fun consumeTokenAtomic(
        packageName: String,
        tokenHash: String,
        statusText: String,
        now: Long,
        allowedStatus: AppApprovalStatus = AppApprovalStatus.ALLOWED,
    ): Int

    @Query(
        "UPDATE app_policies SET pendingRequestTokenHash = NULL, pendingRequestExpiresAtMillis = 0, " +
            "lastRequestStatus = :statusText, lastAutoBackupAtMillis = :completedAtMillis, " +
            "lastInteractionMillis = :updatedAtMillis " +
            "WHERE packageName = :packageName"
    )
    suspend fun updateAutoBackupResult(
        packageName: String,
        statusText: String,
        completedAtMillis: Long?,
        updatedAtMillis: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE app_policies SET status = :pendingStatus, signingCertSha256 = NULL, " +
            "securityAlertMessage = NULL, pendingRequestTokenHash = NULL, " +
            "pendingRequestExpiresAtMillis = 0, lastRequestStatus = :statusText, " +
            "lastInteractionMillis = :timestamp " +
            "WHERE packageName = :packageName"
    )
    suspend fun resetPairing(
        packageName: String,
        statusText: String,
        pendingStatus: AppApprovalStatus = AppApprovalStatus.PENDING_APPROVAL,
        timestamp: Long = System.currentTimeMillis(),
    )

    @Query("DELETE FROM app_policies WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)
}
