# Changelog

Le projet suit **SimVer**.

## [3.6.1] - 2026-12-25

### Correctifs
- Correction de l'option « HTTP (réseau local de confiance) » : `network_security_config.xml` autorise désormais le contrôle dynamique par hôte au niveau OkHttp (`TransportSecurity`) au lieu de bloquer tout le trafic local en clair.
- Restriction stricte du HTTP en clair à l'unique hôte privé/local du serveur configuré (WebDAV ou S3, y compris en mode virtual-host) via `ConnectionSpec.MODERN_TLS` par défaut et un intercepteur OkHttp dédiés ; HTTPS reste inchangé et tout downgrade ou redirection vers un autre hôte HTTP est bloqué.
- Avertissement UI renforcé précisant que les identifiants et le contenu transitent en clair sur le réseau local (avec parsing sûr des URL IPv6/majuscules).
- Tests Robolectric ajoutés (`LocalHttpCleartextPolicyTest`).

## [3.6.0] - 2026-12-24

*Note : la base de code de départ était versionnée `3.5.0` (`versionCode = 30500`).*

### Lot 1 — Protection des backups
- Chiffrement client optionnel des sauvegardes (AES-256-GCM en flux `CLD1`, PBKDF2WithHmacSHA256 210 000 itérations, clé de récupération affichée une fois), désactivé par défaut avec avertissement explicite.
- `android:allowBackup="false"` et exclusion complète des `sharedpref`, `database`, `file` et `root` dans `backup_rules.xml` et `data_extraction_rules.xml`.
- `KeystoreCrypto` échoue bruyamment (`KeystoreCryptoException`) sans jamais retomber silencieusement en clair.

### Lot 2 — Intégrité et atomicité
- Upload vers fichier temporaire puis renommage atomique (`MOVE` WebDAV, `CopyObject` S3, rename SMB/NFS/SAF) sans troncature en place (`"wt"` supprimé sur SAF).
- Manifeste distant `.manifest.json` avec SHA-256, vérifié après upload avant `SYNCED` et avant restauration (fonctionne sur un nouvel appareil).
- La rétention ne supprime les anciennes sauvegardes qu'après vérification de la nouvelle.

### Lot 3 — Transport et import
- `network_security_config.xml` bloque le HTTP global ; HTTPS par défaut, HTTP autorisé uniquement vers un hôte local/privé après activation explicite (« réseau local de confiance »).
- Import JSON avec vérification de `schemaVersion`, plafond de taille (5 Mio) et dialogue de confirmation listant les règles `ALLOWED` et `autoApproveNewApps`.

### Lot 4 — Fiabilité synchro et multi-appareils
- Alertes d'échec, indication « dernière sauvegarde réussie il y a X jours » par app et réconciliation au démarrage des transferts orphelins.
- Classification des erreurs (`TransferErrorClassifier`) : pas de retry sur 401/403/config/intégrité/quota, reprises exponentielles longues sur coupure réseau.
- Destination figée au moment du dépôt et avertissement lors d'un changement de mode/serveur avec des sauvegardes existantes.
- Modèle multi-appareils façon Google Drive : identifiant d'appareil dans les noms collision-free et manifestes, rétention par appareil, restauration inter-appareils.
- Quota par application, contrôle d'espace libre et déduplication par SHA-256.

### Lot 5 — Autorisations, clients et Room
- Portées séparées par application : **Déposer**, **Restaurer**, **Planifier** (à l'approbation et dans les options par app).
- Libellé d'application résolu exclusivement via `PackageManager` (plus d'extra `EXTRA_APP_NAME` utilisé pour le libellé ou la politique).
- Verrouillage optionnel de Clouded par biométrie ou code/PIN (`androidx.biometric`).
- S3 : pagination complète `ListObjectsV2`, support `Session Token` STS (`x-amz-security-token`), affichage des erreurs XML (`<Code>`/`<Message>`).
- WebDAV : suivi sécurisé des redirections `http → https`, blocage strict des downgrades `https → http`, suppression d'`Authorization` en cross-origin.
- `testConnection` sans effet de bord (ne persiste plus le brouillon) avec test réel d'écriture et de suppression d'une sonde temporaire.
- Room v5 avec migrations explicites `3 → 4 → 5`, `exportSchema = true`, suppression du fallback destructif et tests de migration Robolectric.

### Lot 6 — Hygiène et version finale
- Ajout de `README.md` (avec documentation du protocole IPC v3), `LICENSE` (MIT) et `CHANGELOG.md`.
- `.gitignore` enrichi (`*.jks`, `*.keystore`, `*.p12`, `*.pfx`).
- Nettoyage des plugins Gradle inutilisés (`secrets`, `google-services`) et des dépendances commentées inutilisées.
- Activation de la minification release (`isMinifyEnabled = true`, `isShrinkResources = true`) avec règles ProGuard adaptées.
- Extraction des principales chaînes de navigation/titres dans `strings.xml`.
- Bump version `3.5.0` → `3.6.0` (`versionCode = 30600`).
