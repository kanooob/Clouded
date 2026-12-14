package com.example.client

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.ipc.BackupVaultContract
import java.io.File

/**
 * Exemple concis pour une application cliente souhaitant déposer ou récupérer
 * ses sauvegardes dans Clouded via des Intents explicites.
 *
 * Prérequis côté application appelante :
 * 1. Déclarer un FileProvider dans son AndroidManifest.xml pour partager les fichiers à déposer.
 * 2. Lancer les Intents ci-dessous via `rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult())`
 *    afin que Clouded puisse vérifier `callingPackage` et renvoyer `RESULT_OK`.
 */
object BackupVaultClientHelper {

    /**
     * Identifiant du package Clouded (doit correspondre à l'applicationId installé).
     */
    const val CLOUDED_PACKAGE = "com.aistudio.clouded.galaxi"

    /**
     * Crée l'Intent de dépôt d'une sauvegarde locale vers Clouded.
     */
    fun createDepositIntent(
        context: Context,
        callerFileProviderAuthority: String,
        backupFile: File,
        appName: String,
        extension: String = backupFile.extension.ifBlank { "zip" },
        system: String = "android",
    ): Intent {
        val contentUri: Uri = FileProvider.getUriForFile(
            context,
            callerFileProviderAuthority,
            backupFile,
        )
        return Intent(BackupVaultContract.ACTION_DEPOSIT_BACKUP).apply {
            setPackage(CLOUDED_PACKAGE)
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(BackupVaultContract.EXTRA_APP_NAME, appName)
            putExtra(BackupVaultContract.EXTRA_EXTENSION, extension)
            putExtra(BackupVaultContract.EXTRA_SYSTEM, system)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Crée l'Intent pour récupérer la dernière sauvegarde (ou un fichier précis).
     */
    fun createFetchIntent(
        targetFilename: String? = null,
        system: String = "android",
    ): Intent {
        return Intent(BackupVaultContract.ACTION_FETCH_BACKUP).apply {
            setPackage(CLOUDED_PACKAGE)
            putExtra(BackupVaultContract.EXTRA_SYSTEM, system)
            if (!targetFilename.isNullOrBlank()) {
                putExtra(BackupVaultContract.EXTRA_TARGET_FILENAME, targetFilename)
            }
        }
    }

    /**
     * Crée l'Intent pour lister uniquement les noms de sauvegardes disponibles.
     */
    fun createListBackupsIntent(system: String = "android"): Intent {
        return Intent(BackupVaultContract.ACTION_FETCH_BACKUP).apply {
            setPackage(CLOUDED_PACKAGE)
            putExtra(BackupVaultContract.EXTRA_SYSTEM, system)
            putExtra(BackupVaultContract.EXTRA_LIST_ONLY, true)
        }
    }

    /**
     * Lit le nom de fichier généré retourné par Clouded après un DEPOSIT_BACKUP réussi.
     */
    fun extractDepositedFilename(resultData: Intent?): String? =
        resultData?.getStringExtra(BackupVaultContract.EXTRA_FILENAME)

    /**
     * Lit la liste des sauvegardes retournée après un FETCH_BACKUP avec EXTRA_LIST_ONLY = true.
     */
    fun extractBackupList(resultData: Intent?): List<String> =
        resultData?.getStringArrayListExtra(BackupVaultContract.EXTRA_BACKUP_LIST).orEmpty()

    /**
     * Lit l'Uri sécurisé retourné après un FETCH_BACKUP pour copier le fichier restauré.
     */
    fun copyRestoredBackup(
        context: Context,
        resultData: Intent?,
        destinationFile: File,
    ): Boolean {
        val uri = resultData?.data ?: return false
        context.contentResolver.openInputStream(uri)?.use { input ->
            destinationFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: return false
        return true
    }
}
