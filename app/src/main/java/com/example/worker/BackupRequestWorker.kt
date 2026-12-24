package com.example.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.CloudedApplication
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyDao
import com.example.data.local.BackupScheduleFrequency
import com.example.ipc.BackupVaultContract
import com.example.ipc.IpcSecurity
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

class BackupRequestWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val targetPackage = inputData.getString(KEY_TARGET_PACKAGE)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()

        val app = applicationContext as CloudedApplication
        val result = sendBackupRequest(
            context = applicationContext,
            policyDao = app.container.database.appPolicyDao(),
            targetPackage = targetPackage,
            reason = BackupVaultContract.REASON_SCHEDULED,
        )
        return if (result.isSuccess) {
            Result.success()
        } else {
            when (result.exceptionOrNull()) {
                is SecurityException, is IllegalStateException -> Result.failure()
                else -> Result.retry()
            }
        }
    }

    companion object {
        const val KEY_TARGET_PACKAGE = "target_package"
        const val TOKEN_TTL_MILLIS = 15 * 60 * 1000L

        private val secureRandom = SecureRandom()

        fun generateToken(): String {
            val bytes = ByteArray(32)
            secureRandom.nextBytes(bytes)
            return Base64.encodeToString(
                bytes,
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
            )
        }

        fun uniqueWorkName(packageName: String): String = "clouded_auto_request_$packageName"

        fun schedule(
            context: Context,
            packageName: String,
            frequency: BackupScheduleFrequency,
        ) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (frequency == BackupScheduleFrequency.MANUAL || frequency.intervalHours <= 0L) {
                wm.cancelUniqueWork(uniqueWorkName(packageName))
                return
            }

            val request = PeriodicWorkRequestBuilder<BackupRequestWorker>(
                frequency.intervalHours,
                TimeUnit.HOURS,
            )
                .setInputData(workDataOf(KEY_TARGET_PACKAGE to packageName))
                .addTag("clouded_schedule")
                .addTag("clouded_schedule_$packageName")
                .build()

            wm.enqueueUniquePeriodicWork(
                uniqueWorkName(packageName),
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun cancel(context: Context, packageName: String) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(uniqueWorkName(packageName))
        }

        suspend fun sendBackupRequest(
            context: Context,
            policyDao: AppPolicyDao,
            targetPackage: String,
            reason: String,
        ): kotlin.Result<String> = runCatching {
            val policy = policyDao.getByPackage(targetPackage)
                ?: throw IllegalStateException("Application non enregistrée : $targetPackage")
            if (policy.status != AppApprovalStatus.ALLOWED) {
                throw IllegalStateException("Application non autorisée : $targetPackage")
            }
            if (!policy.allowDeposit) {
                throw IllegalStateException("Portée « Déposer » désactivée pour ${policy.appLabel}.")
            }
            if (reason == BackupVaultContract.REASON_SCHEDULED && !policy.allowSchedule) {
                throw IllegalStateException("Portée « Planifier » désactivée pour ${policy.appLabel}.")
            }

            val pinnedCert = policy.signingCertSha256
                ?: throw IllegalStateException("Signature non épinglée pour $targetPackage — ré-appairage requis.")
            val liveCert = IpcSecurity.computeSigningCertSha256(context, targetPackage)
                ?: throw IllegalStateException("Impossible de vérifier la signature de $targetPackage.")
            if (!IpcSecurity.constantTimeEquals(pinnedCert, liveCert)) {
                val alert = "Alerte sécurité : signature modifiée pour ${policy.appLabel}. Demande annulée."
                policyDao.recordSecurityAlert(
                    packageName = targetPackage,
                    alert = alert,
                    statusText = "Demande annulée : signature différente",
                )
                throw SecurityException(alert)
            }

            val token = generateToken()
            val tokenHash = IpcSecurity.sha256String(token)
            val now = System.currentTimeMillis()
            val expiresAtMillis = now + TOKEN_TTL_MILLIS

            val cloudedProof = PendingIntent.getBroadcast(
                context,
                0,
                Intent(),
                PendingIntent.FLAG_IMMUTABLE,
            )

            val requestIntent = Intent(BackupVaultContract.ACTION_REQUEST_BACKUP).apply {
                setPackage(targetPackage)
                putExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, BackupVaultContract.PROTOCOL_VERSION)
                putExtra(BackupVaultContract.EXTRA_REQUEST_TOKEN, token)
                putExtra(BackupVaultContract.EXTRA_REASON, reason)
                putExtra(BackupVaultContract.EXTRA_EXPIRES_AT_MILLIS, expiresAtMillis)
                putExtra(BackupVaultContract.EXTRA_CLOUDED_PACKAGE, context.packageName)
                putExtra(BackupVaultContract.EXTRA_CLOUDED_PROOF, cloudedProof)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }

            val receivers = context.packageManager.queryBroadcastReceivers(requestIntent, 0)
            if (receivers.isEmpty()) {
                val msg = "Aucun récepteur v3 ACTION_REQUEST_BACKUP détecté sur ${policy.appLabel}."
                policyDao.recordBackupRequest(
                    packageName = targetPackage,
                    tokenHash = null,
                    expiresAtMillis = 0L,
                    requestedAtMillis = now,
                    statusText = msg,
                )
                return@runCatching msg
            }

            policyDao.recordBackupRequest(
                packageName = targetPackage,
                tokenHash = tokenHash,
                expiresAtMillis = expiresAtMillis,
                requestedAtMillis = now,
                statusText = if (reason == BackupVaultContract.REASON_MANUAL) {
                    "Demande manuelle envoyée, en attente du fichier…"
                } else {
                    "Demande planifiée envoyée, en attente du fichier…"
                },
            )

            context.sendBroadcast(requestIntent)
            "Demande de sauvegarde envoyée à ${policy.appLabel}."
        }
    }
}
