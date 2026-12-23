package com.example

import com.example.data.crypto.BackupCipher
import com.example.data.crypto.BackupEncryptionException
import com.example.data.prefs.KeystoreCrypto
import com.example.data.prefs.KeystoreCryptoException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Lot1BackupProtectionTest {

    @After
    fun tearDown() {
        KeystoreCrypto.testKeyProvider = null
    }

    @Test(expected = KeystoreCryptoException::class)
    fun `keystore crypto fails loudly when keystore is unavailable instead of returning plaintext`() {
        KeystoreCrypto.testKeyProvider = null
        KeystoreCrypto.encrypt("super_secret_password")
    }

    @Test(expected = KeystoreCryptoException::class)
    fun `keystore crypto decrypt refuses plaintext values`() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        KeystoreCrypto.testKeyProvider = { key }
        KeystoreCrypto.decrypt("plaintext_value_without_prefix")
    }

    @Test(expected = KeystoreCryptoException::class)
    fun `keystore crypto decrypt fails loudly on corrupted ciphertext`() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        KeystoreCrypto.testKeyProvider = { key }
        val encrypted = KeystoreCrypto.encrypt("my_secret")
        val corrupted = encrypted.dropLast(2) + "AA"
        KeystoreCrypto.decrypt(corrupted)
    }

    @Test
    fun `keystore crypto encrypt decrypt round trip with valid key`() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        KeystoreCrypto.testKeyProvider = { key }
        val encrypted = KeystoreCrypto.encrypt("mot_de_passe_test")
        assertTrue(KeystoreCrypto.isEncrypted(encrypted))
        assertNotEquals("mot_de_passe_test", encrypted)
        assertEquals("mot_de_passe_test", KeystoreCrypto.decrypt(encrypted))
    }

    @Test
    fun `backup cipher setup unlock recovery and passphrase rotation`() {
        val setup = BackupCipher.generateSetup(
            passphrase = "phrase-secrete-robuste",
            kdfIterations = 10_000,
        )
        assertTrue(setup.recoveryKey.contains("-"))

        val unlockedWithPass = BackupCipher.unlockWithPassphrase(
            passphrase = "phrase-secrete-robuste",
            saltBase64 = setup.saltBase64,
            kdfIterations = setup.kdfIterations,
            wrappedKeyBase64 = setup.wrappedByPassphraseBase64,
            keyCheckBase64 = setup.keyCheckBase64,
        )
        assertEquals(setup.masterKeyBase64, unlockedWithPass)

        val unlockedWithRecovery = BackupCipher.unlockWithRecoveryKey(
            recoveryKey = setup.recoveryKey.lowercase().replace("-", " "),
            saltBase64 = setup.saltBase64,
            kdfIterations = setup.kdfIterations,
            wrappedRecoveryKeyBase64 = setup.wrappedByRecoveryBase64,
            keyCheckBase64 = setup.keyCheckBase64,
        )
        assertEquals(setup.masterKeyBase64, unlockedWithRecovery)

        val wrongPassFailed = runCatching {
            BackupCipher.unlockWithPassphrase(
                passphrase = "mauvaise-phrase",
                saltBase64 = setup.saltBase64,
                kdfIterations = setup.kdfIterations,
                wrappedKeyBase64 = setup.wrappedByPassphraseBase64,
                keyCheckBase64 = setup.keyCheckBase64,
            )
        }.isFailure
        assertTrue(wrongPassFailed)

        val rotated = BackupCipher.rewrapWithNewPassphrase(
            masterKeyBase64 = setup.masterKeyBase64,
            newPassphrase = "nouvelle-phrase-robuste",
            kdfIterations = 10_000,
        )
        assertEquals(setup.masterKeyBase64, rotated.masterKeyBase64)
        assertEquals(
            setup.masterKeyBase64,
            BackupCipher.unlockWithPassphrase(
                passphrase = "nouvelle-phrase-robuste",
                saltBase64 = rotated.saltBase64,
                kdfIterations = rotated.kdfIterations,
                wrappedKeyBase64 = rotated.wrappedByPassphraseBase64,
                keyCheckBase64 = rotated.keyCheckBase64,
            ),
        )
    }

    @Test
    fun `backup cipher chunked encrypt decrypt round trip including exact boundary and empty file`() {
        val setup = BackupCipher.generateSetup(
            passphrase = "backup-test-passphrase",
            kdfIterations = 10_000,
        )
        val sizes = listOf(0, 1, 4095, 4096, 4097, 10_500)
        for (size in sizes) {
            val plainFile = File.createTempFile("cld_plain_$size", ".bin")
            val encFile = File.createTempFile("cld_enc_$size", ".cldenc")
            val decFile = File.createTempFile("cld_dec_$size", ".bin")
            try {
                val originalBytes = ByteArray(size) { (it * 31 + 7).toByte() }
                plainFile.writeBytes(originalBytes)

                BackupCipher.encryptFile(
                    sourceFile = plainFile,
                    destinationFile = encFile,
                    masterKeyBase64 = setup.masterKeyBase64,
                    chunkSize = 4096,
                )
                assertTrue("File should be detected as encrypted for size=$size", BackupCipher.isEncryptedFile(encFile))
                if (size > 16) {
                    assertFalse(encFile.readBytes().contentEquals(originalBytes))
                }

                val decryptedSize = BackupCipher.decryptFile(
                    sourceFile = encFile,
                    destinationFile = decFile,
                    masterKeyBase64 = setup.masterKeyBase64,
                )
                assertEquals(size.toLong(), decryptedSize)
                assertArrayEquals("Mismatch for size=$size", originalBytes, decFile.readBytes())
            } finally {
                plainFile.delete()
                encFile.delete()
                decFile.delete()
            }
        }
    }

    @Test(expected = BackupEncryptionException::class)
    fun `backup cipher rejects tampered ciphertext`() {
        val setup = BackupCipher.generateSetup(
            passphrase = "backup-tamper-passphrase",
            kdfIterations = 10_000,
        )
        val plainFile = File.createTempFile("cld_plain_tamper", ".bin")
        val encFile = File.createTempFile("cld_enc_tamper", ".cldenc")
        val decFile = File.createTempFile("cld_dec_tamper", ".bin")
        try {
            plainFile.writeBytes("Contenu confidentiel de sauvegarde".toByteArray())
            BackupCipher.encryptFile(plainFile, encFile, setup.masterKeyBase64, chunkSize = 4096)
            val tampered = encFile.readBytes()
            tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
            encFile.writeBytes(tampered)
            BackupCipher.decryptFile(encFile, decFile, setup.masterKeyBase64)
        } finally {
            plainFile.delete()
            encFile.delete()
            decFile.delete()
        }
    }
}
