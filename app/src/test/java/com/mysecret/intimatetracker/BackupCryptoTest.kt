package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.sync.BackupCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupCryptoTest {

    @Test
    fun `encrypt then decrypt restores the bytes`() {
        val root = Files.createTempDirectory("backup-crypto").toFile()
        val plain = File(root, "plain.bin").apply {
            writeBytes(ByteArray(128 * 1024) { (it * 31 % 251).toByte() })
        }
        val encrypted = File(root, "enc.bin")
        val decrypted = File(root, "dec.bin")

        BackupCrypto.encrypt(plain, encrypted, "123456")
        assertTrue(BackupCrypto.isEncrypted(encrypted))
        assertFalse(BackupCrypto.isEncrypted(plain))

        BackupCrypto.decrypt(encrypted, decrypted, "123456")
        assertArrayEquals(plain.readBytes(), decrypted.readBytes())

        root.deleteRecursively()
    }

    @Test(expected = BackupCrypto.WrongPassphraseException::class)
    fun `wrong passphrase fails`() {
        val root = Files.createTempDirectory("backup-crypto-wrong").toFile()
        val plain = File(root, "plain.bin").apply { writeText("hello") }
        val encrypted = File(root, "enc.bin")
        BackupCrypto.encrypt(plain, encrypted, "123456")

        try {
            BackupCrypto.decrypt(encrypted, File(root, "dec.bin"), "654321")
        } finally {
            root.deleteRecursively()
        }
    }
}
