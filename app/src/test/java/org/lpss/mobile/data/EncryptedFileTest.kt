package org.lpss.mobile.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.KeyGenerator

class EncryptedFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** Android Keystore 出錯丟的是 RuntimeException，呼叫端沒接會閃退 */
    @Test
    fun keystoreFailureIsSecurityException() {
        val file = File(folder.root, "a.bin")
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        EncryptedFile(file) { key }.save(byteArrayOf(1))
        val broken = EncryptedFile(file) { throw ProviderException("Keystore key generation failed") }
        assertThrows(GeneralSecurityException::class.java) { broken.save(byteArrayOf(1)) }
        assertThrows(GeneralSecurityException::class.java) { broken.load() }
    }

    /** 只讀了開頭也要驗證整份：檔案被改過就不可用 */
    @Test
    fun tamperedFileIsRejectedEvenWhenPartlyRead() {
        val file = File(folder.root, "a.bin")
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val encrypted = EncryptedFile(file) { key }
        encrypted.save(ByteArray(100_000) { it.toByte() })
        assertArrayEquals(ByteArray(100_000) { it.toByte() }, encrypted.load())
        file.writeBytes(file.readBytes().also { it[it.size - 1000] = (it[it.size - 1000] + 1).toByte() })
        assertThrows(GeneralSecurityException::class.java) { encrypted.read { it.read() } }
    }
}
