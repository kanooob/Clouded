package com.example.ui.screens

import com.example.data.prefs.VaultSettingsRepository
import com.example.ipc.BackupVaultContract

/**
 * Génère le prompt prêt à coller pour permettre à une IA d'intégrer facilement
 * le protocole définitif Clouded IPC v3 dans n'importe quelle application Android.
 */
object CloudedIntegrationPrompt {

    fun build(cloudedPackage: String): String = """
        Tu dois intégrer la sauvegarde et la restauration sécurisées avec l'application Android **Clouded** (`$cloudedPackage`) en utilisant EXCLUSIVEMENT le **protocole définitif Clouded IPC v${BackupVaultContract.PROTOCOL_VERSION}** (aucune rétro-compatibilité).

        ### Téléchargement de Clouded (si non installé)
        - Si Clouded (`$cloudedPackage`) n'est pas installé sur l'appareil (résolution d'Intent impossible), proposer à l'utilisateur de télécharger la dernière version depuis GitHub Releases :
          `${VaultSettingsRepository.GITHUB_RELEASES_URL}`

        ### Objectifs à implémenter dans mon application
        1. **Restauration dès le premier lancement** (compatible avec le **mode strict** de Clouded) :
           - Au tout premier démarrage de l'app (quand il n'y a pas encore de données locales et qu'on n'a pas encore fait la vérification), proposer/lancer un `ACTION_FETCH` via `ActivityResultLauncher` (`StartActivityForResult`).
           - Si `RESULT_OK` et `EXTRA_HAS_BACKUP == true` : copier `result.data?.data` dans un fichier temporaire, vérifier son intégrité avec `EXTRA_SHA256`, épingler `EXTRA_CLOUDED_CERT_SHA256`, puis restaurer les données.
           - Si `RESULT_OK` et `EXTRA_HAS_BACKUP == false` : l'app est bien appairée avec Clouded mais aucune sauvegarde n'existe encore (premier lancement vierge — enregistrer `EXTRA_CLOUDED_CERT_SHA256` et marquer la vérification comme faite).
           - Si `RESULT_CANCELED` : lire `EXTRA_ERROR_CODE` (`ACCESS_DENIED`, `SIGNATURE_MISMATCH`, `PROTOCOL_MISMATCH`, etc.) et `EXTRA_ERROR`, afficher un message clair sans bloquer l'application.
        2. **Envoi manuel ou automatique d'une sauvegarde vers Clouded** (`ACTION_DEPOSIT`) :
           - Créer le fichier de sauvegarde dans un dossier exposé par `FileProvider`.
           - Calculer son SHA-256 hex (64 caractères minuscules).
           - Lancer `ACTION_DEPOSIT` via `ActivityResultLauncher` avec `EXTRA_STREAM` (URI `content://`), `FLAG_GRANT_READ_URI_PERMISSION`, `EXTRA_PROTOCOL_VERSION = ${BackupVaultContract.PROTOCOL_VERSION}`, `EXTRA_APP_NAME`, `EXTRA_EXTENSION`, `EXTRA_SYSTEM = "android"` et `EXTRA_SHA256`.
           - Enregistrer `EXTRA_CLOUDED_CERT_SHA256` au retour `RESULT_OK`.
        3. **Répondre aux demandes de sauvegarde initiées par Clouded** (`ACTION_REQUEST_BACKUP` -> `ACTION_BACKGROUND_DEPOSIT`) :
           - Ajouter un bouton/flux d'appairage (`ACTION_CONNECT`) si l'utilisateur veut connecter Clouded sans restaurer ni envoyer tout de suite.
           - Déclarer un `BroadcastReceiver` exporté écoutant `${BackupVaultContract.ACTION_REQUEST_BACKUP}`.
           - Vérifier OBLIGATOIREMENT l'authenticité de Clouded avant d'envoyer quoi que ce soit :
             - `EXTRA_PROTOCOL_VERSION == ${BackupVaultContract.PROTOCOL_VERSION}`
             - `EXTRA_CLOUDED_PROOF` (`PendingIntent`) -> `creatorPackage == "$cloudedPackage"`
             - Sur API 34+, `sentFromPackage` (s'il est non null) == `"$cloudedPackage"`
             - Certificat SHA-256 actif de `$cloudedPackage` égal (en temps constant) à l'empreinte épinglée sauvegardée lors de `CONNECT` / `FETCH` / `DEPOSIT`
             - Demande non expirée (`EXTRA_EXPIRES_AT_MILLIS`)
           - Générer l'archive (utiliser `WorkManager` `OneTimeWorkRequest` si cela peut dépasser 5 secondes — le jeton reste valable 15 min ; sinon `goAsync()`), puis répondre par broadcast explicite (`setPackage("$cloudedPackage")`) avec l'action `${BackupVaultContract.ACTION_BACKGROUND_DEPOSIT}` contenant :
             - `EXTRA_PROTOCOL_VERSION = ${BackupVaultContract.PROTOCOL_VERSION}`
             - `EXTRA_CALLER_PROOF = PendingIntent.getBroadcast(context, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)`
             - `EXTRA_REQUEST_TOKEN` (le jeton reçu tel quel)
             - `EXTRA_STREAM` (URI `content://` de notre `FileProvider` avec `FLAG_GRANT_READ_URI_PERMISSION`)
             - `EXTRA_SHA256`, `EXTRA_APP_NAME`, `EXTRA_EXTENSION`, `EXTRA_SYSTEM = "android"`.
        4. **Vérifier si la sauvegarde est à jour SANS télécharger le fichier complet** :
           - Chaque archive déposée possède un petit fichier compagnon `<nom_du_fichier>.sha256` (64 caractères hex minuscules) stocké juste à côté.
           - Pour vérifier rapidement l'état à jour sans rapatrier toute l'archive, lancer soit `ACTION_CONNECT`, soit `ACTION_FETCH` avec `EXTRA_LIST_ONLY = true` (et optionnellement `EXTRA_TARGET_FILENAME` pour cibler un fichier précis).
           - Au retour `RESULT_OK`, lire `EXTRA_HAS_BACKUP`, `EXTRA_FILENAME`, `EXTRA_SHA256` (peut être null pour une ancienne sauvegarde sans empreinte), `EXTRA_SIZE_BYTES` et `EXTRA_TIMESTAMP_SECONDS`.
           - Comparer `EXTRA_SHA256` en temps constant (insensible à la casse) avec le SHA-256 local : s'ils diffèrent ou si l'empreinte est absente, lancer un `ACTION_FETCH` normal (sans `EXTRA_LIST_ONLY`) pour télécharger le fichier.

        ### Contraintes de sécurité strictes (à respecter impérativement)
        - NE JAMAIS demander de permission de stockage large (`READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `READ_MEDIA_*`).
        - TOUJOURS passer par `FileProvider` (`content://`) et `ActivityResultLauncher` (jamais `FLAG_ACTIVITY_NEW_TASK` qui casse `callingPackage`).
        - TOUJOURS vérifier `EXTRA_PROTOCOL_VERSION == ${BackupVaultContract.PROTOCOL_VERSION}` et épingler `EXTRA_CLOUDED_CERT_SHA256` dans des préférences privées (`MODE_PRIVATE` ou DataStore).
        - Ne jamais loguer `EXTRA_REQUEST_TOKEN`.

        ### Référence exacte du contrat Clouded IPC v${BackupVaultContract.PROTOCOL_VERSION}
        - Package Clouded : `$cloudedPackage`
        - Lien de téléchargement officiel (GitHub Releases) : `${VaultSettingsRepository.GITHUB_RELEASES_URL}`
        - Actions (ActivityResult) :
          - `${BackupVaultContract.ACTION_CONNECT}`
          - `${BackupVaultContract.ACTION_DEPOSIT}`
          - `${BackupVaultContract.ACTION_FETCH}`
        - Actions (Broadcast) :
          - Clouded -> App : `${BackupVaultContract.ACTION_REQUEST_BACKUP}`
          - App -> Clouded : `${BackupVaultContract.ACTION_BACKGROUND_DEPOSIT}`
        - Clés Extras principales :
          - Protocole : `${BackupVaultContract.EXTRA_PROTOCOL_VERSION}` (Int = ${BackupVaultContract.PROTOCOL_VERSION})
          - Dépôt : `${BackupVaultContract.EXTRA_APP_NAME}`, `${BackupVaultContract.EXTRA_EXTENSION}`, `${BackupVaultContract.EXTRA_SYSTEM}`, `${BackupVaultContract.EXTRA_SHA256}`, `Intent.EXTRA_STREAM`
          - Fetch : `${BackupVaultContract.EXTRA_TARGET_FILENAME}`, `${BackupVaultContract.EXTRA_LIST_ONLY}` (Boolean), `${BackupVaultContract.EXTRA_INCLUDE_BACKUP_LIST}` (Boolean)
          - Sorties : `${BackupVaultContract.EXTRA_CONNECTED}`, `${BackupVaultContract.EXTRA_HAS_BACKUP}`, `${BackupVaultContract.EXTRA_BACKUP_COUNT}`, `${BackupVaultContract.EXTRA_BACKUP_LIST}`, `${BackupVaultContract.EXTRA_FILENAME}`, `${BackupVaultContract.EXTRA_SHA256}` (renvoyé aussi avec `ACTION_CONNECT` et `EXTRA_LIST_ONLY = true`), `${BackupVaultContract.EXTRA_SIZE_BYTES}`, `${BackupVaultContract.EXTRA_TIMESTAMP_SECONDS}`, `${BackupVaultContract.EXTRA_CLOUDED_PACKAGE}`, `${BackupVaultContract.EXTRA_CLOUDED_CERT_SHA256}`
          - Demande / Réponse : `${BackupVaultContract.EXTRA_REQUEST_TOKEN}`, `${BackupVaultContract.EXTRA_REASON}`, `${BackupVaultContract.EXTRA_EXPIRES_AT_MILLIS}`, `${BackupVaultContract.EXTRA_CLOUDED_PROOF}`, `${BackupVaultContract.EXTRA_CALLER_PROOF}`
          - Erreurs : `${BackupVaultContract.EXTRA_ERROR_CODE}`, `${BackupVaultContract.EXTRA_ERROR}`
        - Codes d'erreur : `PROTOCOL_MISMATCH`, `CALLER_UNVERIFIED`, `UNSUPPORTED_ACTION`, `ACCESS_DENIED`, `SIGNATURE_MISMATCH`, `INVALID_URI`, `INTEGRITY_FAILED`, `BACKUP_NOT_FOUND`, `STORAGE_UNAVAILABLE`, `SIZE_LIMIT_EXCEEDED`, `INTERNAL_ERROR`.

        ### XML requis dans mon app (`AndroidManifest.xml` et `res/xml/file_paths.xml`)
        ```xml
        <queries>
            <package android:name="$cloudedPackage" />
        </queries>

        <application ...>
            <provider
                android:name="androidx.core.content.FileProvider"
                android:authorities="${'$'}{applicationId}.fileprovider"
                android:exported="false"
                android:grantUriPermissions="true">
                <meta-data
                    android:name="android.support.FILE_PROVIDER_PATHS"
                    android:resource="@xml/file_paths" />
            </provider>

            <receiver
                android:name=".clouded.CloudedBackupRequestReceiver"
                android:exported="true">
                <intent-filter>
                    <action android:name="${BackupVaultContract.ACTION_REQUEST_BACKUP}" />
                </intent-filter>
            </receiver>
        </application>
        ```
        ```xml
        <!-- res/xml/file_paths.xml -->
        <?xml version="1.0" encoding="utf-8"?>
        <paths>
            <cache-path name="backups" path="backups/" />
            <files-path name="backup_files" path="backups/" />
        </paths>
        ```

        Analyse d'abord la structure et le format de sauvegarde actuel de mon projet, puis implémente :
        1. Un helper `CloudedVaultClient` (sécurité, SHA-256, pinning certificat, création/vérification des Intents v3).
        2. La vérification de restauration dès le premier lancement (avec gestion propre du cas `EXTRA_HAS_BACKUP == false` et du refus en mode strict).
        3. Une option dans les paramètres pour sauvegarder, restaurer et connecter Clouded.
        4. Le `CloudedBackupRequestReceiver` (avec `WorkManager` si la création d'archive peut être longue).
        5. Une vérification légère d'état à jour par empreinte `EXTRA_SHA256` (`EXTRA_LIST_ONLY = true` ou `ACTION_CONNECT`) avant de télécharger une archive complète.
    """.trimIndent()
}
