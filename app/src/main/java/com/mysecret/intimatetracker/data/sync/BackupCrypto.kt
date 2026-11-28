package com.mysecret.intimatetracker.data.sync

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份包的端到端加密。
 *
 * 用口令派生密钥（PBKDF2-HMAC-SHA256），而不是 Android Keystore：Keystore 里的密钥
 * 换机 / 恢复出厂后解不开，备份就失去意义了。代价是口令丢失 = 备份无法恢复，
 * 所以 UI 必须明确警告。
 *
 * 文件格式：`ITB1` + 版本(1B) + 迭代次数(4B) + salt(16B) + nonce(12B) + AES-GCM 密文。
 * 每个文件独立加密，照片可以按文件增量上传、单独校验。
 */
object BackupCrypto {

    private const val MAGIC = "ITB1"
    private const val VERSION: Byte = 1
    private const val ITERATIONS = 120_000
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 1_000_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val HEADER_BYTES = 4 + 1 + 4 + SALT_BYTES + NONCE_BYTES

    class WrongPassphraseException : Exception("备份密码不正确")

    fun isEncrypted(file: File): Boolean {
        if (!file.isFile || file.length() < 4) return false
        return runCatching {
            file.inputStream().buffered().use { input ->
                val magic = ByteArray(4)
                input.read(magic) == 4 && magic.contentEquals(MAGIC.toByteArray(Charsets.US_ASCII))
            }
        }.getOrDefault(false)
    }

    fun encrypt(input: File, output: File, passphrase: String) {
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key(passphrase, salt), GCMParameterSpec(128, nonce))
        }
        output.parentFile?.mkdirs()
        output.outputStream().buffered().use { fileOut ->
            fileOut.write(MAGIC.toByteArray(Charsets.US_ASCII))
            fileOut.write(VERSION.toInt())
            fileOut.write(ByteBuffer.allocate(4).putInt(ITERATIONS).array())
            fileOut.write(salt)
            fileOut.write(nonce)
            CipherOutputStream(fileOut, cipher).use { cipherOut ->
                input.inputStream().buffered().use { it.copyTo(cipherOut) }
            }
        }
    }

    /** @throws WrongPassphraseException 口令不对或文件被改动 */
    fun decrypt(input: File, output: File, passphrase: String) {
        output.parentFile?.mkdirs()
        try {
            input.inputStream().buffered().use { fileIn ->
                val header = ByteArray(HEADER_BYTES)
                readFully(fileIn, header)
                if (!header.copyOfRange(0, 4).contentEquals(MAGIC.toByteArray(Charsets.US_ASCII))) {
                    throw IllegalArgumentException("不是本应用的加密备份")
                }
                val iterations = ByteBuffer.wrap(header, 5, 4).int
                    .coerceIn(MIN_ITERATIONS, MAX_ITERATIONS)
                val salt = header.copyOfRange(9, 9 + SALT_BYTES)
                val nonce = header.copyOfRange(9 + SALT_BYTES, HEADER_BYTES)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, key(passphrase, salt, iterations), GCMParameterSpec(128, nonce))
                }
                output.outputStream().buffered().use { fileOut ->
                    // 不用 CipherInputStream：部分 Android 版本会把 GCM 校验失败吞掉，
                    // 结果是写出一份「看起来正常」的垃圾明文。这里手动 update/doFinal，
                    // 让 AEADBadTagException 一定抛出来。
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = fileIn.read(buffer)
                        if (read < 0) break
                        val chunk = cipher.update(buffer, 0, read)
                        if (chunk != null && chunk.isNotEmpty()) fileOut.write(chunk)
                    }
                    val tail = cipher.doFinal()
                    if (tail.isNotEmpty()) fileOut.write(tail)
                }
            }
        } catch (e: AEADBadTagException) {
            output.delete()
            throw WrongPassphraseException()
        } catch (e: BadPaddingException) {
            output.delete()
            throw WrongPassphraseException()
        } catch (e: IOException) {
            output.delete()
            throw e
        } catch (e: Exception) {
            output.delete()
            throw e
        }
    }

    private fun key(passphrase: String, salt: ByteArray, iterations: Int = ITERATIONS): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return try {
            val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
            SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun readFully(input: java.io.InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) throw IOException("备份文件不完整")
            offset += read
        }
    }
}
