# Clouded

Coffre-fort Android de sauvegarde centralisée pour applications tierces compatibles avec le **protocole IPC v3** (`fr.galaxie.clouded.ipc.v3.*`).

## Fonctionnalités principales

- **Multi-stockage** : interne privé, dossier externe / carte SD (SAF sans permission large), Nextcloud, ownCloud, WebDAV, SMB/Samba (SMB2/3), NFSv3 (sans root) et stockage objet compatible S3 (AWS S3, MinIO, R2, B2, Scaleway avec support `Session Token` STS et pagination `ListObjectsV2`).
- **Chiffrement client facultatif (AES-256-GCM)** : désactivé par défaut avec avertissement explicite. Une fois activé, chaque sauvegarde est chiffrée en flux (`CLD1`, blocs de 1 Mio, clé dérivée PBKDF2WithHmacSHA256 210 000 itérations) avant l'envoi, avec clé de récupération affichée une seule fois.
- **Intégrité et atomicité** : écriture systématique vers un fichier temporaire suivie d'un renommage atomique (`MOVE` / `CopyObject` / rename SAF). Un manifeste distant (`.manifest.json` avec SHA-256 chiffré et en clair) est vérifié après chaque upload avant le passage à `SYNCED` et avant toute restauration (compatible nouveau téléphone). La rétention ne supprime les anciens fichiers qu'après vérification du nouveau.
- **Transport sécurisé** : HTTPS obligatoire par défaut (`ConnectionSpec.MODERN_TLS` et intercepteur `TransportSecurity`). Le HTTP en clair n'est accepté que vers l'hôte privé/local exact du serveur configuré (WebDAV ou S3) après consentement explicite (« réseau local de confiance »). `network_security_config.xml` conserve uniquement les autorités système (`system`) et délègue ce filtrage dynamique par hôte à OkHttp (Android ne supportant pas les IP locales dynamiques en XML statique). Les redirections WebDAV `http → https` sont suivies, mais tout downgrade `https → http` ou redirection HTTP vers un autre hôte est refusé.
- **Modèle multi-appareils (façon Google Drive)** :
  - Même nom d'utilisateur (`vaultUser`) sur plusieurs téléphones = coffre partagé.
  - Nom d'utilisateur différent = coffres séparés.
  - Chaque sauvegarde embarque un identifiant d'appareil dans son nom (`<tsMillis>-<dev8>-<rand4>-<app>.<ext>`) et dans son manifeste.
  - La rétention s'applique **par appareil** : un téléphone ne supprime jamais les sauvegardes d'un autre.
  - La restauration peut récupérer une sauvegarde créée sur un autre appareil du même utilisateur.
- **Fiabilité de synchronisation** : réconciliation automatique au démarrage des transferts orphelins (`PENDING`/`IN_PROGRESS`), retries intelligents (aucun retry sur 401/403/config/intégrité/quota, reprises longues exponentielles sur coupure réseau), destination figée au moment du dépôt, quota par application, contrôle d'espace libre et déduplication par empreinte SHA-256.
- **Sécurité & autorisations** :
  - Épinglage SHA-256 du certificat de signature de chaque application appelante.
  - Libellé d'application résolu exclusivement via `PackageManager` (jamais depuis l'extra fourni par l'appelant).
  - Portées séparées par application : **Déposer**, **Restaurer**, **Planifier**.
  - Verrouillage optionnel de Clouded par biométrie ou code/PIN de l'appareil.
  - `android:allowBackup="false"` et règles d'exclusion complètes (`sharedpref`, `database`, `file`, `root`).
  - Import JSON protégé par vérification du `schemaVersion`, plafond de taille (5 Mio) et écran de confirmation listant les règles `ALLOWED` et `autoApproveNewApps`.
- **Base de données Room** : migrations explicites (`3 → 4 → 5`), export du schéma (`exportSchema = true`), aucun fallback destructif.

## Protocole IPC v3

Toutes les communications IPC exigent `EXTRA_PROTOCOL_VERSION = 3`.

### Actions Client → Clouded (`ActivityResultLauncher` / `startActivityForResult`)

| Action | Rôle | Portée requise |
| --- | --- | --- |
| `fr.galaxie.clouded.ipc.v3.ACTION_CONNECT` | Vérifier la connexion et l'existence de sauvegardes | App autorisée |
| `fr.galaxie.clouded.ipc.v3.ACTION_DEPOSIT` | Déposer une sauvegarde (`content://` appartenant à l'appelant) | `Déposer` |
| `fr.galaxie.clouded.ipc.v3.ACTION_FETCH` | Lister (`EXTRA_LIST_ONLY=true`) ou restaurer une sauvegarde | `Restaurer` (pour restauration) |

L'identité de l'appelant est vérifiée via `Activity.callingPackage` + `callingActivity` + certificat de signature SHA-256 épinglé.

### Actions en arrière-plan (planification)

| Action | Direction | Sécurité |
| --- | --- | --- |
| `fr.galaxie.clouded.ipc.v3.ACTION_REQUEST_BACKUP` | Clouded → Client (broadcast explicite) | `EXTRA_CLOUDED_PROOF` (`PendingIntent` immuable) + jeton unique à usage unique (15 min) + portée `Planifier` |
| `fr.galaxie.clouded.ipc.v3.ACTION_BACKGROUND_DEPOSIT` | Client → Clouded (`BackupDepositReceiver`) | `EXTRA_CALLER_PROOF` (`PendingIntent` immuable) + `sentFromPackage` (API 34+) + certificat épinglé + hash SHA-256 du jeton consommé atomiquement + portée `Déposer` |

### Extras principaux

- **Entrées** : `EXTRA_PROTOCOL_VERSION` (`Int = 3`), `EXTRA_APP_NAME` (ignoré pour le libellé de sécurité, résolu via `PackageManager`), `EXTRA_EXTENSION`, `EXTRA_SYSTEM`, `EXTRA_SHA256`, `EXTRA_TARGET_FILENAME`, `EXTRA_LIST_ONLY`, `EXTRA_INCLUDE_BACKUP_LIST`.
- **Sorties** : `EXTRA_PROTOCOL_VERSION`, `EXTRA_CLOUDED_PACKAGE`, `EXTRA_CLOUDED_CERT_SHA256`, `EXTRA_CONNECTED`, `EXTRA_HAS_BACKUP`, `EXTRA_BACKUP_COUNT`, `EXTRA_BACKUP_LIST`, `EXTRA_FILENAME`, `EXTRA_SHA256`, `EXTRA_SIZE_BYTES`, `EXTRA_TIMESTAMP_SECONDS`.
- **Planification** : `EXTRA_REQUEST_TOKEN`, `EXTRA_REASON` (`scheduled` / `manual`), `EXTRA_EXPIRES_AT_MILLIS`, `EXTRA_CLOUDED_PROOF`, `EXTRA_CALLER_PROOF`.
- **Erreurs** (`EXTRA_ERROR_CODE` + `EXTRA_ERROR`) : `PROTOCOL_MISMATCH`, `CALLER_UNVERIFIED`, `UNSUPPORTED_ACTION`, `ACCESS_DENIED`, `SIGNATURE_MISMATCH`, `INVALID_URI`, `INTEGRITY_FAILED`, `BACKUP_NOT_FOUND`, `STORAGE_UNAVAILABLE`, `SIZE_LIMIT_EXCEEDED`, `INTERNAL_ERROR`.
- **Taille max IPC** : `500 Mio` (`524 288 000` octets).

## Versioning

Le projet suit **SimVer** (version courante : `3.6.1`, `versionCode = 30601`).

## Licence

Distribué sous licence MIT. Voir [LICENSE](LICENSE).
