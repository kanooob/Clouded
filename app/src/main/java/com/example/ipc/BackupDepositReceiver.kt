package com.example.ipc

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.IntentCompat
import com.example.CloudedApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Récepteur exporté v3 permettant aux applications clientes autorisées de déposer
 * leur sauvegarde en arrière-plan UNIQUEMENT en réponse à une demande ACTION_REQUEST_BACKUP.
 *
 * Chaîne de sécurité obligatoire sur toutes les versions Android (API 24 à 36) :
 * 1. `EXTRA_PROTOCOL_VERSION == 3`
 * 2. `EXTRA_CALLER_PROOF` (`PendingIntent` immuable) -> `creatorPackage` garanti par l'OS
 * 3. Sur API 34+, `sentFromPackage` doit correspondre exactement à `creatorPackage` (s'il est fourni)
 * 4. Certificat SHA-256 actif de `creatorPackage` identique à l'empreinte épinglée
 * 5. Jeton unique vérifié via son hash SHA-256 et consommé atomiquement
 * 6. URI `content://` strictement possédée par `creatorPackage` + intégrité SHA-256 optionnelle
 */
class BackupDepositReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != BackupVaultContract.ACTION_BACKGROUND_DEPOSIT) return

        val protocolVersion = intent.getIntExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, -1)
        if (protocolVersion != BackupVaultContract.PROTOCOL_VERSION) return

        val callerProof = IntentCompat.getParcelableExtra(
            intent,
            BackupVaultContract.EXTRA_CALLER_PROOF,
            PendingIntent::class.java,
        )
        val verifiedCallerPackage = IpcSecurity.extractPendingIntentCreator(callerProof) ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val reportedSender = sentFromPackage
            if (!reportedSender.isNullOrBlank() && reportedSender != verifiedCallerPackage) {
                return
            }
        }

        val requestToken = intent.getStringExtra(BackupVaultContract.EXTRA_REQUEST_TOKEN)
        if (requestToken.isNullOrBlank()) return

        val sourceUri = extractSourceUri(intent) ?: return

        val extraExtension = intent.getStringExtra(BackupVaultContract.EXTRA_EXTENSION)
        val extraSystem = intent.getStringExtra(BackupVaultContract.EXTRA_SYSTEM)
        val extraSha256 = intent.getStringExtra(BackupVaultContract.EXTRA_SHA256)

        val pendingResult = goAsync()
        val app = context.applicationContext as CloudedApplication
        val repo = app.container.backupRepository

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val matchedPolicy = repo.verifyAndConsumeBackgroundToken(
                    verifiedCallerPackage = verifiedCallerPackage,
                    rawToken = requestToken,
                ) ?: return@launch
                if (!matchedPolicy.allowDeposit) return@launch

                val verifiedAppLabel = repo.resolveInstalledAppLabel(matchedPolicy.packageName)
                val depositResult = repo.stageAndEnqueueDeposit(
                    sourceUri = sourceUri,
                    callingPackage = matchedPolicy.packageName,
                    extraAppName = verifiedAppLabel,
                    extraExtension = extraExtension,
                    extraSystem = extraSystem,
                    expectedSha256 = extraSha256,
                    verifyCallerOwnership = true,
                )

                val now = System.currentTimeMillis()
                if (depositResult.isSuccess) {
                    val record = depositResult.getOrThrow()
                    repo.recordAutoBackupResult(
                        packageName = matchedPolicy.packageName,
                        statusText = "Reçue et vérifiée : ${record.fileName}",
                        completedAtMillis = now,
                    )
                } else {
                    val err = depositResult.exceptionOrNull()?.message ?: "Échec du dépôt automatique."
                    repo.recordAutoBackupResult(
                        packageName = matchedPolicy.packageName,
                        statusText = err,
                        completedAtMillis = matchedPolicy.lastAutoBackupAtMillis,
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun extractSourceUri(intent: Intent): Uri? {
        intent.data?.let { return it }
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { return it }
        val clip = intent.clipData
        if (clip != null && clip.itemCount > 0) {
            return clip.getItemAt(0).uri
        }
        return null
    }
}
