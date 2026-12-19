package com.example.ipc

/**
 * Contrat IPC définitif de Clouded — Protocole v3 (aucune rétro-compatibilité).
 *
 * Toutes les opérations s'appuient sur une authentification mutuelle vérifiée par l'OS :
 * - Activités (`ACTION_CONNECT`, `ACTION_DEPOSIT`, `ACTION_FETCH`) :
 *   identité garantie par `Activity.callingPackage` + épinglage SHA-256 du certificat de signature.
 * - Demandes Clouded → Client (`ACTION_REQUEST_BACKUP`) :
 *   `EXTRA_CLOUDED_PROOF` (PendingIntent immuable) + vérification du certificat SHA-256 de Clouded.
 * - Réponses Client → Clouded (`ACTION_BACKGROUND_DEPOSIT`) :
 *   `EXTRA_CALLER_PROOF` (PendingIntent immuable) + `sentFromPackage` (API 34+) + certificat épinglé
 *   + jeton cryptographique à usage unique stocké uniquement sous forme de hash SHA-256.
 */
object BackupVaultContract {
    const val PROTOCOL_VERSION = 3

    // Actions client -> Clouded (via startActivityForResult / ActivityResultLauncher)
    const val ACTION_CONNECT = "fr.galaxie.clouded.ipc.v3.ACTION_CONNECT"
    const val ACTION_DEPOSIT = "fr.galaxie.clouded.ipc.v3.ACTION_DEPOSIT"
    const val ACTION_FETCH = "fr.galaxie.clouded.ipc.v3.ACTION_FETCH"

    // Action Clouded -> client (broadcast explicite vers le receiver du client)
    const val ACTION_REQUEST_BACKUP = "fr.galaxie.clouded.ipc.v3.ACTION_REQUEST_BACKUP"

    // Action client -> Clouded (broadcast explicite en réponse à ACTION_REQUEST_BACKUP)
    const val ACTION_BACKGROUND_DEPOSIT = "fr.galaxie.clouded.ipc.v3.ACTION_BACKGROUND_DEPOSIT"

    // Version de protocole (obligatoire dans tous les Intents v3)
    const val EXTRA_PROTOCOL_VERSION = "EXTRA_PROTOCOL_VERSION"

    // Entrées communes / dépôt
    const val EXTRA_APP_NAME = "EXTRA_APP_NAME"
    const val EXTRA_EXTENSION = "EXTRA_EXTENSION"
    const val EXTRA_SYSTEM = "EXTRA_SYSTEM"
    const val EXTRA_SHA256 = "EXTRA_SHA256"

    // Entrées récupération (ACTION_FETCH)
    const val EXTRA_TARGET_FILENAME = "EXTRA_TARGET_FILENAME"
    const val EXTRA_LIST_ONLY = "EXTRA_LIST_ONLY"
    const val EXTRA_INCLUDE_BACKUP_LIST = "EXTRA_INCLUDE_BACKUP_LIST"

    // Sorties communes / dépôt / récupération
    const val EXTRA_CONNECTED = "EXTRA_CONNECTED"
    const val EXTRA_CLOUDED_PACKAGE = "EXTRA_CLOUDED_PACKAGE"
    const val EXTRA_CLOUDED_CERT_SHA256 = "EXTRA_CLOUDED_CERT_SHA256"
    const val EXTRA_HAS_BACKUP = "EXTRA_HAS_BACKUP"
    const val EXTRA_BACKUP_COUNT = "EXTRA_BACKUP_COUNT"
    const val EXTRA_BACKUP_LIST = "EXTRA_BACKUP_LIST"
    const val EXTRA_FILENAME = "EXTRA_FILENAME"
    const val EXTRA_SIZE_BYTES = "EXTRA_SIZE_BYTES"
    const val EXTRA_TIMESTAMP_SECONDS = "EXTRA_TIMESTAMP_SECONDS"

    // Authentification mutuelle & demandes planifiées
    const val EXTRA_REQUEST_TOKEN = "EXTRA_REQUEST_TOKEN"
    const val EXTRA_REASON = "EXTRA_REASON"
    const val EXTRA_EXPIRES_AT_MILLIS = "EXTRA_EXPIRES_AT_MILLIS"
    const val EXTRA_CLOUDED_PROOF = "EXTRA_CLOUDED_PROOF"
    const val EXTRA_CALLER_PROOF = "EXTRA_CALLER_PROOF"

    const val REASON_SCHEDULED = "scheduled"
    const val REASON_MANUAL = "manual"

    // Codes d'erreur normalisés (EXTRA_ERROR_CODE + message lisible dans EXTRA_ERROR)
    const val EXTRA_ERROR = "EXTRA_ERROR"
    const val EXTRA_ERROR_CODE = "EXTRA_ERROR_CODE"

    const val ERROR_PROTOCOL_MISMATCH = "PROTOCOL_MISMATCH"
    const val ERROR_CALLER_UNVERIFIED = "CALLER_UNVERIFIED"
    const val ERROR_UNSUPPORTED_ACTION = "UNSUPPORTED_ACTION"
    const val ERROR_ACCESS_DENIED = "ACCESS_DENIED"
    const val ERROR_SIGNATURE_MISMATCH = "SIGNATURE_MISMATCH"
    const val ERROR_INVALID_URI = "INVALID_URI"
    const val ERROR_INTEGRITY_FAILED = "INTEGRITY_FAILED"
    const val ERROR_BACKUP_NOT_FOUND = "BACKUP_NOT_FOUND"
    const val ERROR_STORAGE_UNAVAILABLE = "STORAGE_UNAVAILABLE"
    const val ERROR_SIZE_LIMIT_EXCEEDED = "SIZE_LIMIT_EXCEEDED"
    const val ERROR_INTERNAL = "INTERNAL_ERROR"

    // Taille maximale acceptée pour un transfert IPC (500 Mio)
    const val MAX_BACKUP_BYTES = 500L * 1024L * 1024L
}
