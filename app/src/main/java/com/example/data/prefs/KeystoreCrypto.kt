package com.example.data.prefs

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class KeystoreCryptoException(message: String, cause: Throwable? = null) :
    SecurityException(message, cause)

object KeystoreCrypto {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "clouded_webdav_credentials_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH_BYTES = 12
    private const val PREFIX_ENC = "v1:"

    /**
     * Hook réservé exclusivement aux tests unitaires JVM/Robolectric où AndroidKeyStore
     * n'est pas disponible. En production, null -> AndroidKeyStore obligatoire et échec explicite.
     */
    @Volatile
    internal var testKeyProvider: (() -> SecretKey)? = null

    fun isEncrypted(storedValue: String): Boolean = storedValue.startsWith(PREFIX_ENC)

    private fun getOrCreateSecretKey(): SecretKey {
        testKeyProvider?.let { return it() }

        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    /**
     * Chiffre [plainText] via Android Keystore (AES-256-GCM).
     * Échoue bruyamment en levant [KeystoreCryptoException] si le chiffrement est impossible :
     * aucun fallback en clair silencieux.
     */
    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            if (iv == null || iv.size != IV_LENGTH_BYTES) {
                throw KeystoreCryptoException("IV AES-GCM invalide généré par le Keystore.")
            }
            val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
            PREFIX_ENC + Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (e: KeystoreCryptoException) {
            throw e
        } catch (e: Exception) {
            throw KeystoreCryptoException(
                "Échec du chiffrement Android Keystore : impossible de protéger les identifiants (${e.javaClass.simpleName}).",
                e,
            )
        }
    }

    /**
     * Déchiffre une valeur produite par [encrypt].
     * Lève [KeystoreCryptoException] si le format est invalide, si la clé a changé ou si
     * l'authentification GCM échoue.
     */
    fun decrypt(storedValue: String): String {
        if (storedValue.isEmpty()) return ""
        if (!storedValue.startsWith(PREFIX_ENC)) {
            throw KeystoreCryptoException(
                "Valeur stockée non chiffrée ou préfixe inconnu (refus de lecture silencieuse).",
            )
        }
        return try {
            val payload = Base64.decode(storedValue.removePrefix(PREFIX_ENC), Base64.NO_WRAP)
            if (payload.size <= IV_LENGTH_BYTES) {
                throw KeystoreCryptoException("Charge chiffrée tronquée ou corrompue.")
            }
            val iv = payload.copyOfRange(0, IV_LENGTH_BYTES)
            val cipherText = payload.copyOfRange(IV_LENGTH_BYTES, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
            String(cipher.doFinal(cipherText), StandardCharsets.UTF_8)
        } catch (e: KeystoreCryptoException) {
            throw e
        } catch (e: Exception) {
            throw KeystoreCryptoException(
                "Échec du déchiffrement Android Keystore : identifiants illisibles (${e.javaClass.simpleName}).",
                e,
            )
        }
    }
}
