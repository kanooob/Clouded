package com.example

import android.app.Application
import com.example.data.BackupRepository
import com.example.data.local.AppDatabase
import com.example.data.local.LocalVaultStorage
import com.example.data.prefs.VaultSettingsRepository
import com.example.data.remote.NfsStorageClient
import com.example.data.remote.S3StorageClient
import com.example.data.remote.SmbStorageClient
import com.example.data.remote.WebDavClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    val database: AppDatabase by lazy { AppDatabase.build(application) }
    val settingsRepository: VaultSettingsRepository by lazy { VaultSettingsRepository(application) }
    val localVaultStorage: LocalVaultStorage by lazy { LocalVaultStorage(application) }
    val webDavClient: WebDavClient by lazy { WebDavClient() }
    val smbStorageClient: SmbStorageClient by lazy { SmbStorageClient() }
    val nfsStorageClient: NfsStorageClient by lazy { NfsStorageClient() }
    val s3StorageClient: S3StorageClient by lazy { S3StorageClient() }
    val backupRepository: BackupRepository by lazy {
        BackupRepository(
            context = application,
            database = database,
            settingsRepository = settingsRepository,
            localVaultStorage = localVaultStorage,
            webDavClient = webDavClient,
            s3StorageClient = s3StorageClient,
            smbStorageClient = smbStorageClient,
            nfsStorageClient = nfsStorageClient,
        )
    }
}

class CloudedApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            runCatching {
                container.backupRepository.reconcileOrphanedTransfers()
            }
        }
    }
}
