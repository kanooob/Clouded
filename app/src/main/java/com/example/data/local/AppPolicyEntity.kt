package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class AppApprovalStatus {
    ALLOWED,
    DENIED,
    PENDING_APPROVAL,
}

enum class BackupScheduleFrequency(
    val label: String,
    val intervalHours: Long,
) {
    MANUAL("Manuelle", 0L),
    EVERY_6_HOURS("6h", 6L),
    EVERY_12_HOURS("12h", 12L),
    DAILY("24h", 24L),
    WEEKLY("7j", 168L),
}

@Entity(tableName = "app_policies")
data class AppPolicyEntity(
    @PrimaryKey
    val packageName: String,
    val appLabel: String,
    val status: AppApprovalStatus,
    val signingCertSha256: String? = null,
    val lastInteractionMillis: Long = System.currentTimeMillis(),
    val scheduleFrequency: BackupScheduleFrequency = BackupScheduleFrequency.MANUAL,
    val lastRequestAtMillis: Long? = null,
    val lastAutoBackupAtMillis: Long? = null,
    val lastRequestStatus: String? = null,
    val securityAlertMessage: String? = null,
    val pendingRequestTokenHash: String? = null,
    val pendingRequestExpiresAtMillis: Long = 0L,
    val maxQuotaBytes: Long = 0L,
    val allowDeposit: Boolean = true,
    val allowRestore: Boolean = true,
    val allowSchedule: Boolean = true,
)
