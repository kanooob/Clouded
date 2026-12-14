package com.example.ipc

object BackupVaultContract {
    const val ACTION_DEPOSIT_BACKUP = "com.backupvault.action.DEPOSIT_BACKUP"
    const val ACTION_FETCH_BACKUP = "com.backupvault.action.FETCH_BACKUP"

    // Deposit inputs
    const val EXTRA_APP_NAME = "EXTRA_APP_NAME"
    const val EXTRA_EXTENSION = "EXTRA_EXTENSION"
    const val EXTRA_SYSTEM = "EXTRA_SYSTEM"

    // Deposit outputs
    const val EXTRA_FILENAME = "EXTRA_FILENAME"

    // Fetch inputs
    const val EXTRA_TARGET_FILENAME = "EXTRA_TARGET_FILENAME"
    const val EXTRA_LIST_ONLY = "EXTRA_LIST_ONLY"

    // Fetch outputs
    const val EXTRA_BACKUP_LIST = "EXTRA_BACKUP_LIST"

    // Error output
    const val EXTRA_ERROR = "EXTRA_ERROR"
}
