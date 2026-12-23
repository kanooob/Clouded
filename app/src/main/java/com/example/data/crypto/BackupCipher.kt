package com.example.data.crypto

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupEncryptionException(message: String, cause: Throwable? = null) :
    SecurityException(message, cause)

class BackupEncryptionLockedException(message: String = "Sauvegarde chiffrée : saisissez votre phrase secrète ou clé de récupération dans les réglages.") :
    SecurityException(message)

/**
 * Matériel cryptographique généré lors de l'activation du chiffrement optionnel.
 * [recoveryKey] n'est JAMAIS persisté et doit être affiché une seule fois à l'utilisateur.
 */
data class BackupEncryptionSetupResult(
    val masterKeyBase64: String,
    val saltBase64: String,
    val kdfIterations: Int,
    val wrappedByPassphraseBase64: String,
    val wrappedByRecoveryBase64: String,
    val keyCheckBase64: String,
    val recoveryKey: String,
)

/**
 * Chiffrement client optionnel des sauvegardes avant envoi vers tout backend (WebDAV, S3, SMB, NFS, SAF, interne).
 *
 * Modèle d'enveloppe :
 * - Une clé maître aléatoire AES-256 est générée à l'activation.
 * - La phrase secrète dérive une KEK via PBKDF2-HMAC-SHA256 (210 000 itérations par défaut) qui enveloppe la clé maître.
 * - Une clé de récupération haute entropie (Base32 groupée) dérive une seconde KEK qui enveloppe la même clé maître.
 * - Chaque fichier utilise un sel aléatoire -> clé de fichier unique via HMAC-SHA256, et un chiffrement
 *   AES-256-GCM par blocs (1 Mio par défaut) avec AAD liant l'en-tête, l'index de bloc et le drapeau final
 *   pour empêcher tout réordonnancement, troncature ou échange entre fichiers.
 */
object BackupCipher {

    const val ENCRYPTED_FILE_EXTENSION = ".cldenc"
    const val HEADER_VERSION: Byte = 1
    const val DEFAULT_KDF_ITERATIONS = 210_000
    const val MIN_PASSPHRASE_LENGTH = 8
    const val DEFAULT_CHUNK_SIZE = 1024 * 1024 // 1 MiB

    private val MAGIC = byteArrayOf('C'.code.toByte(), 'L'.code.toByte(), 'D'.code.toByte(), '1'.code.toByte())
    private const val HEADER_SIZE = 4 + 1 + 4 + 16 + 8 // magic(4) + ver(1) + chunkSize(4) + fileSalt(16) + baseNonce(8) = 33
    private const val KEY_BYTES = 32
    private const val SALT_BYTES = 16
    private const val BASE_NONCE_BYTES = 8
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = 16
    private const val RECOVERY_ENTROPY_BYTES = 20 // 160 bits -> 32 Base32 chars (8 groups of 4)
    private const val CHECK_PLAINTEXT = "CLOUDED_BACKUP_KEY_OK_V1"
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    private val secureRandom = SecureRandom()

    fun isEncryptedFileName(fileName: String): Boolean =
        fileName.endsWith(ENCRYPTED_FILE_EXTENSION, ignoreCase = true)

    fun isEncryptedFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < HEADER_SIZE) return false
        return try {
            val magic = ByteArray(MAGIC.size)
            file.inputStream().use { src ->
                val read = src.read(magic)
                read == MAGIC.size && magic.contentEquals(MAGIC)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun generateSetup(
        passphrase: String,
        kdfIterations: Int = DEFAULT_KDF_ITERATIONS,
    ): BackupEncryptionSetupResult {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "La phrase secrète doit contenir au moins $MIN_PASSPHRASE_LENGTH caractères."
        }
        require(kdfIterations >= 10_000) {
            "Nombre d'itérations KDF insuffisant."
        }

        val masterKey = ByteArray(KEY_BYTES).also { secureRandom.nextBytes(it) }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val recoveryKey = generateRecoveryKey()
        val normalizedRecovery = normalizeRecoveryKey(recoveryKey)

        val passKek = deriveKey(passphrase.toCharArray(), salt, kdfIterations)
        val recKek = deriveKey(normalizedRecovery.toCharArray(), salt, kdfIterations)

        val wrappedByPass = wrapBytes(passKek, masterKey)
        val wrappedByRec = wrapBytes(recKek, masterKey)
        val keyCheck = wrapBytes(
            SecretKeySpec(masterKey, "AES"),
            CHECK_PLAINTEXT.toByteArray(StandardCharsets.UTF_8),
        )

        return BackupEncryptionSetupResult(
            masterKeyBase64 = encodeB64(masterKey),
            saltBase64 = encodeB64(salt),
            kdfIterations = kdfIterations,
            wrappedByPassphraseBase64 = encodeB64(wrappedByPass),
            wrappedByRecoveryBase64 = encodeB64(wrappedByRec),
            keyCheckBase64 = encodeB64(keyCheck),
            recoveryKey = recoveryKey,
        )
    }

    fun rewrapWithNewPassphrase(
        masterKeyBase64: String,
        newPassphrase: String,
        recoveryKey: String? = null,
        existingRecoveryWrappedBase64: String = "",
        kdfIterations: Int = DEFAULT_KDF_ITERATIONS,
    ): BackupEncryptionSetupResult {
        require(newPassphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "La phrase secrète doit contenir au moins $MIN_PASSPHRASE_LENGTH caractères."
        }
        val masterKey = decodeB64(masterKeyBase64)
        require(masterKey.size == KEY_BYTES) { "Clé maître invalide." }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val passKek = deriveKey(newPassphrase.toCharArray(), salt, kdfIterations)
        val wrappedByPass = wrapBytes(passKek, masterKey)

        val effectiveRecoveryKey = recoveryKey?.takeIf { it.isNotBlank() } ?: generateRecoveryKey()
        val recKek = deriveKey(normalizeRecoveryKey(effectiveRecoveryKey).toCharArray(), salt, kdfIterations)
        val wrappedByRec = wrapBytes(recKek, masterKey)
        val keyCheck = wrapBytes(
            SecretKeySpec(masterKey, "AES"),
            CHECK_PLAINTEXT.toByteArray(StandardCharsets.UTF_8),
        )

        return BackupEncryptionSetupResult(
            masterKeyBase64 = encodeB64(masterKey),
            saltBase64 = encodeB64(salt),
            kdfIterations = kdfIterations,
            wrappedByPassphraseBase64 = encodeB64(wrappedByPass),
            wrappedByRecoveryBase64 = encodeB64(wrappedByRec),
            keyCheckBase64 = encodeB64(keyCheck),
            recoveryKey = effectiveRecoveryKey,
        )
    }

    fun unlockWithPassphrase(
        passphrase: String,
        saltBase64: String,
        kdfIterations: Int,
        wrappedKeyBase64: String,
        keyCheckBase64: String,
    ): String {
        if (passphrase.isEmpty()) {
            throw BackupEncryptionException("Phrase secrète vide.")
        }
        return unlockWithSecret(
            secret = passphrase,
            saltBase64 = saltBase64,
            kdfIterations = kdfIterations,
            wrappedKeyBase64 = wrappedKeyBase64,
            keyCheckBase64 = keyCheckBase64,
            errorMessage = "Phrase secrète incorrecte ou métadonnées corrompues.",
        )
    }

    fun unlockWithRecoveryKey(
        recoveryKey: String,
        saltBase64: String,
        kdfIterations: Int,
        wrappedRecoveryKeyBase64: String,
        keyCheckBase64: String,
    ): String {
        val normalized = normalizeRecoveryKey(recoveryKey)
        if (normalized.isEmpty()) {
            throw BackupEncryptionException("Clé de récupération vide.")
        }
        return unlockWithSecret(
            secret = normalized,
            saltBase64 = saltBase64,
            kdfIterations = kdfIterations,
            wrappedKeyBase64 = wrappedRecoveryKeyBase64,
            keyCheckBase64 = keyCheckBase64,
            errorMessage = "Clé de récupération incorrecte ou métadonnées corrompues.",
        )
    }

    private fun unlockWithSecret(
        secret: String,
        saltBase64: String,
        kdfIterations: Int,
        wrappedKeyBase64: String,
        keyCheckBase64: String,
        errorMessage: String,
    ): String {
        return try {
            val salt = decodeB64(saltBase64)
            val wrapped = decodeB64(wrappedKeyBase64)
            val check = decodeB64(keyCheckBase64)
            val kek = deriveKey(secret.toCharArray(), salt, kdfIterations)
            val masterKey = unwrapBytes(kek, wrapped)
            if (masterKey.size != KEY_BYTES) {
                throw BackupEncryptionException(errorMessage)
            }
            if (check.isNotEmpty()) {
                val decodedCheck = String(
                    unwrapBytes(SecretKeySpec(masterKey, "AES"), check),
                    StandardCharsets.UTF_8,
                )
                if (decodedCheck != CHECK_PLAINTEXT) {
                    throw BackupEncryptionException(errorMessage)
                }
            }
            encodeB64(masterKey)
        } catch (e: BackupEncryptionException) {
            throw e
        } catch (e: Exception) {
            throw BackupEncryptionException(errorMessage, e)
        }
    }

    fun encryptFile(
        sourceFile: File,
        destinationFile: File,
        masterKeyBase64: String,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
    ): Long {
        val masterKey = decodeB64(masterKeyBase64)
        require(masterKey.size == KEY_BYTES) { "Clé maître de chiffrement invalide." }
        require(chunkSize in 4096..(16 * 1024 * 1024)) { "Taille de bloc invalide." }
        destinationFile.parentFile?.mkdirs()

        sourceFile.inputStream().use { src ->
            destinationFile.outputStream().use { dst ->
                return encryptStream(src, dst, masterKey, chunkSize)
            }
        }
    }

    fun decryptFile(
        sourceFile: File,
        destinationFile: File,
        masterKeyBase64: String,
    ): Long {
        val masterKey = decodeB64(masterKeyBase64)
        require(masterKey.size == KEY_BYTES) { "Clé maître de déchiffrement invalide." }
        destinationFile.parentFile?.mkdirs()

        try {
            sourceFile.inputStream().use { src ->
                destinationFile.outputStream().use { dst ->
                    return decryptStream(src, dst, masterKey)
                }
            }
        } catch (e: Exception) {
            destinationFile.delete()
            if (e is BackupEncryptionException) throw e
            throw BackupEncryptionException(
                "Échec du déchiffrement de la sauvegarde (clé invalide ou fichier altéré).",
                e,
            )
        }
    }

    fun encryptStream(
        input: InputStream,
        output: OutputStream,
        masterKey: ByteArray,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
    ): Long {
        val fileSalt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val baseNonce = ByteArray(BASE_NONCE_BYTES).also { secureRandom.nextBytes(it) }
        val fileKey = deriveFileKey(masterKey, fileSalt)

        val header = ByteBuffer.allocate(HEADER_SIZE).apply {
            put(MAGIC)
            put(HEADER_VERSION)
            putInt(chunkSize)
            put(fileSalt)
            put(baseNonce)
        }.array()

        val bufferedIn = BufferedInputStream(input, chunkSize)
        val out = DataOutputStream(BufferedOutputStream(output))
        out.write(header)
        var writtenBytes = HEADER_SIZE.toLong()

        val readBuf = ByteArray(chunkSize)
        val nextByteBuf = ByteArray(1)
        var chunkIndex = 0

        var bytesRead = readFullyUpTo(bufferedIn, readBuf)
        while (true) {
            val isLast = if (bytesRead < chunkSize) {
                true
            } else {
                val peek = bufferedIn.read(nextByteBuf)
                if (peek <= 0) {
                    true
                } else {
                    // Push peeked byte into next iteration after encrypting current full chunk
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    val iv = buildChunkIv(baseNonce, chunkIndex)
                    cipher.init(Cipher.ENCRYPT_MODE, fileKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                    cipher.updateAAD(buildChunkAad(header, chunkIndex, isLast = false))
                    val encrypted = cipher.doFinal(readBuf, 0, bytesRead)
                    out.writeInt(encrypted.size)
                    out.write(encrypted)
                    writtenBytes += 4L + encrypted.size.toLong()
                    chunkIndex++

                    readBuf[0] = nextByteBuf[0]
                    val rest = readFullyUpTo(bufferedIn, readBuf, offset = 1)
                    bytesRead = 1 + rest
                    false
                }
            }

            if (isLast) {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                val iv = buildChunkIv(baseNonce, chunkIndex)
                cipher.init(Cipher.ENCRYPT_MODE, fileKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(buildChunkAad(header, chunkIndex, isLast = true))
                val encrypted = cipher.doFinal(readBuf, 0, bytesRead)
                out.writeInt(encrypted.size)
                out.write(encrypted)
                writtenBytes += 4L + encrypted.size.toLong()
                break
            }
        }

        out.flush()
        return writtenBytes
    }

    fun decryptStream(
        input: InputStream,
        output: OutputStream,
        masterKey: ByteArray,
    ): Long {
        val dataIn = DataInputStream(BufferedInputStream(input))
        val header = ByteArray(HEADER_SIZE)
        try {
            dataIn.readFully(header)
        } catch (e: EOFException) {
            throw BackupEncryptionException("En-tête de fichier chiffré incomplet.", e)
        }

        val bb = ByteBuffer.wrap(header)
        val magic = ByteArray(MAGIC.size).also { bb.get(it) }
        if (!magic.contentEquals(MAGIC)) {
            throw BackupEncryptionException("Format de sauvegarde chiffrée non reconnu.")
        }
        val version = bb.get()
        if (version != HEADER_VERSION) {
            throw BackupEncryptionException("Version de format chiffré non supportée : $version.")
        }
        val chunkSize = bb.int
        if (chunkSize < 4096 || chunkSize > 16 * 1024 * 1024) {
            throw BackupEncryptionException("Taille de bloc de sauvegarde chiffrée invalide.")
        }
        val fileSalt = ByteArray(SALT_BYTES).also { bb.get(it) }
        val baseNonce = ByteArray(BASE_NONCE_BYTES).also { bb.get(it) }
        val fileKey = deriveFileKey(masterKey, fileSalt)

        val bufferedOut = BufferedOutputStream(output)
        var totalPlainBytes = 0L
        var chunkIndex = 0
        var sawFinalChunk = false

        while (true) {
            val cipherLen = try {
                dataIn.readInt()
            } catch (_: EOFException) {
                break
            }
            if (cipherLen < GCM_TAG_BYTES || cipherLen > chunkSize + GCM_TAG_BYTES) {
                throw BackupEncryptionException("Taille de bloc chiffré invalide.")
            }
            val encryptedChunk = ByteArray(cipherLen)
            try {
                dataIn.readFully(encryptedChunk)
            } catch (e: EOFException) {
                throw BackupEncryptionException("Sauvegarde chiffrée tronquée.", e)
            }

            // Detect whether this is the final chunk by checking if any byte follows
            dataIn.mark(1)
            val hasMore = dataIn.read() != -1
            if (hasMore) {
                dataIn.reset()
            }
            val isLast = !hasMore

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val iv = buildChunkIv(baseNonce, chunkIndex)
            cipher.init(Cipher.DECRYPT_MODE, fileKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(buildChunkAad(header, chunkIndex, isLast = isLast))
            val plain = try {
                cipher.doFinal(encryptedChunk)
            } catch (e: Exception) {
                throw BackupEncryptionException(
                    "Authentification AES-GCM échouée : phrase/clé invalide ou fichier altéré.",
                    e,
                )
            }
            bufferedOut.write(plain)
            totalPlainBytes += plain.size.toLong()
            chunkIndex++
            if (isLast) {
                sawFinalChunk = true
                break
            }
        }

        if (!sawFinalChunk) {
            throw BackupEncryptionException("Sauvegarde chiffrée vide ou incomplète.")
        }

        bufferedOut.flush()
        return totalPlainBytes
    }

    fun generateRecoveryKey(): String {
        val entropy = ByteArray(RECOVERY_ENTROPY_BYTES).also { secureRandom.nextBytes(it) }
        val encoded = base32Encode(entropy)
        return encoded.chunked(4).joinToString("-")
    }

    fun normalizeRecoveryKey(raw: String): String =
        raw.trim().uppercase(Locale.ROOT).replace("-", "").replace(" ", "")

    private fun deriveKey(secret: CharArray, salt: ByteArray, iterations: Int): SecretKey {
        val spec = PBEKeySpec(secret, salt, iterations, KEY_BYTES * 8)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val derived = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(derived, "AES")
    }

    private fun deriveFileKey(masterKey: ByteArray, fileSalt: ByteArray): SecretKey {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(masterKey, "HmacSHA256"))
        val derived = mac.doFinal(fileSalt)
        return SecretKeySpec(derived.copyOf(KEY_BYTES), "AES")
    }

    private fun buildChunkIv(baseNonce: ByteArray, chunkIndex: Int): ByteArray {
        val iv = ByteArray(GCM_IV_BYTES)
        System.arraycopy(baseNonce, 0, iv, 0, BASE_NONCE_BYTES)
        ByteBuffer.wrap(iv, BASE_NONCE_BYTES, 4).putInt(chunkIndex)
        return iv
    }

    private fun buildChunkAad(header: ByteArray, chunkIndex: Int, isLast: Boolean): ByteArray {
        return ByteBuffer.allocate(header.size + 5).apply {
            put(header)
            putInt(chunkIndex)
            put(if (isLast) 1.toByte() else 0.toByte())
        }.array()
    }

    private fun wrapBytes(kek: SecretKey, payload: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, kek)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(payload)
        return ByteBuffer.allocate(iv.size + encrypted.size).apply {
            put(iv)
            put(encrypted)
        }.array()
    }

    private fun unwrapBytes(kek: SecretKey, combined: ByteArray): ByteArray {
        if (combined.size <= GCM_IV_BYTES + GCM_TAG_BYTES) {
            throw BackupEncryptionException("Clé enveloppée corrompue.")
        }
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = combined.copyOfRange(GCM_IV_BYTES, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun readFullyUpTo(input: InputStream, buffer: ByteArray, offset: Int = 0): Int {
        var total = 0
        while (offset + total < buffer.size) {
            val read = input.read(buffer, offset + total, buffer.size - offset - total)
            if (read <= 0) break
            total += read
        }
        return total
    }

    private fun base32Encode(data: ByteArray): String {
        val out = StringBuilder((data.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                out.append(BASE32_ALPHABET[(buffer ushr bitsLeft) and 0x1F])
            }
        }
        if (bitsLeft > 0) {
            out.append(BASE32_ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        }
        return out.toString()
    }

    private fun encodeB64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun decodeB64(b64: String): ByteArray =
        if (b64.isBlank()) ByteArray(0) else Base64.getDecoder().decode(b64)
}
