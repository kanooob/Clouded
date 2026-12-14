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

    @Query("UPDATE app_policies SET status = :status, lastInteractionMillis = :timestamp WHERE packageName = :packageName")
    suspend fun updateStatus(
        packageName: String,
        status: AppApprovalStatus,
        timestamp: Long = System.currentTimeMillis(),
    )

    @Query("DELETE FROM app_policies WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)
}
