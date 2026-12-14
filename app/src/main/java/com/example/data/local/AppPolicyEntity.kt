package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class AppApprovalStatus {
    ALLOWED,
    DENIED,
    PENDING_APPROVAL,
}

@Entity(tableName = "app_policies")
data class AppPolicyEntity(
    @PrimaryKey
    val packageName: String,
    val appLabel: String,
    val status: AppApprovalStatus,
    val lastInteractionMillis: Long = System.currentTimeMillis(),
)
