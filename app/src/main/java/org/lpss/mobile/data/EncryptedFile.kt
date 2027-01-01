package org.lpss.mobile.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 加密存檔（AES-GCM），每次整份取代。檔案格式：IV 長度（1 byte）＋ IV ＋ 密文。 */
class EncryptedFile(private val file: File, private val key: () -> SecretKey = ::keystoreKey) {

    @Throws(IOException::class, GeneralSecurityException::class)
    fun save(plain: ByteArray) = write { it.write(plain) }

    /**
     * 邊寫邊加密，資料很大時不必整份放在記憶體。[block] 丟例外（例如下載中斷）時不存，舊的還在。
     */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun <T> write(block: (OutputStream) -> T): T = keystoreErrors {
        // IV 由系統產生：Android Keystore 不接受自己指定的 IV
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        // 先寫暫存檔再換名，寫到一半中斷時舊的還在
        val temp = File(file.path + ".tmp")
        try {
            val result = temp.outputStream().use { raw ->
                raw.write(cipher.iv.size)
                raw.write(cipher.iv)
                val plain = EncryptingStream(raw, cipher).buffered(CHUNK)
                block(plain).also {
                    plain.flush()
                    raw.write(cipher.doFinal())
                }
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            result
        } finally {
            temp.delete()
        }
    }

    /** 還沒存過回傳 null；檔案損壞、被改過或金鑰不符時丟例外。 */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun load(): ByteArray? = read { it.readBytes() }

    /**
     * 邊讀邊解密。還沒存過回傳 null；檔案損壞、被改過或金鑰不符時丟例外。
     * 讀到最後才驗得出有沒有被改過，所以 [block] 不可把內容拿去別處用，只能用回傳值。
     */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun <T> read(block: (InputStream) -> T): T? = keystoreErrors {
        if (!file.exists()) return@keystoreErrors null
        file.inputStream().use { raw ->
            val input = DataInputStream(raw)
            val iv = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
            }
            val plain = DecryptingStream(raw, cipher)
            block(plain).also {
                // 沒讀完的也要讀到底，才會驗證
                val rest = ByteArray(CHUNK)
                while (plain.read(rest) >= 0) Unit
            }
        }
    }

    /** 一次只加密一小段：整份交給 Android Keystore 的話，它會一直複製放大，十幾 MB 就記憶體不足。 */
    private class EncryptingStream(private val raw: OutputStream, private val cipher: Cipher) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            for (start in off until off + len step CHUNK) {
                cipher.update(b, start, minOf(CHUNK, off + len - start))?.let(raw::write)
            }
        }
    }

    private class DecryptingStream(private val raw: InputStream, private val cipher: Cipher) : InputStream() {
        private val encrypted = ByteArray(CHUNK)
        private var plain = ByteArray(0)
        private var position = 0
        private var finished = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (position == plain.size) {
                if (finished) return -1
                val count = raw.read(encrypted)
                finished = count < 0
                plain = (if (finished) cipher.doFinal() else cipher.update(encrypted, 0, count)) ?: ByteArray(0)
                position = 0
            }
            val count = minOf(len, plain.size - position)
            plain.copyInto(b, off, position, position + count)
            position += count
            return count
        }
    }

    /** Android Keystore 出錯丟的是 [ProviderException]（RuntimeException），轉成呼叫端都有處理的類別，才不會閃退。 */
    private inline fun <T> keystoreErrors(block: () -> T): T = try {
        block()
    } catch (e: ProviderException) {
        throw GeneralSecurityException("Keystore 失敗", e)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val CHUNK = 32 * 1024
    }
}

private const val KEYSTORE = "AndroidKeyStore"

/** 沿用最早只有人員名單時的名稱，改掉的話已經存的檔案就解不開 */
private const val KEY_ALIAS = "lpss-employees"

/** 加密金鑰，存在 Android Keystore，拿不出手機；第一次使用時建立。 */
@Synchronized
private fun keystoreKey(): SecretKey {
    val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
        init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
    }.generateKey()
}
