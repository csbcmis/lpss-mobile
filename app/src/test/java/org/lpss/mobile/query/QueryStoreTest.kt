package org.lpss.mobile.query

import org.lpss.mobile.data.EncryptedFile
import org.json.JSONException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import javax.crypto.KeyGenerator

class QueryStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val store by lazy { QueryStore(EncryptedFile(File(folder.root, "contractors.bin")) { key }, ::parseContractors) }

    private fun json(count: Int) = List(count) {
        """{"personId":"******%04d","name":"黃〇明","vendor":"測試{廠商}\\\"[1]","kind":"長約","employment":"在職",""".format(it % 10_000) +
            """"contractEnd":"","applyStart":"","applyEnd":"","bans":[{"start":"2026-01-01","end":""}]}"""
    }.joinToString(",", "[", "]").toByteArray()

    /** 含中文、跳脫字元與括號，而且比一段（32 KB）大很多，存取都要一致 */
    @Test
    fun savedDataCanBeLoaded() {
        assertNull(store.load())
        val saved = store.save(1_798_000_000_000, ByteArrayInputStream(json(5_000)))
        assertEquals(5_000, saved.items.size)
        assertEquals("測試{廠商}\\\"[1]", saved.items.last().vendor)
        assertEquals(saved, store.load())
    }

    /** 下載到一半斷線：手機上仍是完整的舊資料，也不留暫存檔 */
    @Test
    fun interruptedDownloadKeepsOldData() {
        val old = store.save(1, ByteArrayInputStream(json(3)))
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("連線中斷")
        }
        val half = json(5_000).let { it.copyOf(it.size / 2) }
        assertThrows(IOException::class.java) { store.save(2, SequenceInputStream(ByteArrayInputStream(half), broken)) }
        assertEquals(old, store.load())
        assertArrayEquals(arrayOf("contractors.bin"), folder.root.list())
    }

    /** 收到的內容不完整但沒有斷線錯誤，也不可取代舊的 */
    @Test
    fun truncatedDataKeepsOldData() {
        val old = store.save(1, ByteArrayInputStream(json(3)))
        val full = json(3)
        for (size in listOf(0, 1, full.size / 2, full.size - 1)) {
            assertThrows("$size", JSONException::class.java) { store.save(2, ByteArrayInputStream(full.copyOf(size))) }
        }
        assertEquals(old, store.load())
    }

    /** 相同的文字共用同一個物件，省記憶體 */
    @Test
    fun repeatedTextIsShared() {
        val items = store.save(1, ByteArrayInputStream(json(2))).items
        assertSame(items[0].vendor, items[1].vendor)
        assertSame(items[0].contractEnd, items[1].applyEnd)
    }
}
