package org.lpss.mobile.scan

import org.lpss.mobile.data.EncryptedFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

class PlatePhotoTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val jpeg = ByteArray(100_000) { it.toByte() }

    private fun store() = PlatePhotoStore(File(folder.root, "photos/20261229_120000")) { EncryptedFile(it) { key } }

    /** 照片連同車牌、時間一起存 */
    @Test
    fun savedPhotoCanBeLoaded() {
        val file = store().save(PlatePhoto("ABC1234", true, 1_798_000_000_000, jpeg))!!
        val loaded = store().load(file)!!
        assertEquals("ABC1234", loaded.plate)
        assertTrue(loaded.confirmed)
        assertEquals(1_798_000_000_000, loaded.wallMillis)
        assertArrayEquals(jpeg, loaded.jpeg)
    }

    /** 檔名和內容都看不到車牌；同一秒的兩張不可互相覆蓋 */
    @Test
    fun fileDoesNotRevealPlate() {
        val photo = PlatePhoto("ABC1234", false, 1_798_000_000_000, "JPEG-DATA".toByteArray())
        val files = List(2) { store().save(photo)!! }
        assertEquals(2, files.toSet().size)
        files.forEach {
            val raw = it.path + String(it.readBytes(), Charsets.ISO_8859_1)
            assertFalse(raw.contains("ABC1234"))
            assertFalse(raw.contains("JPEG-DATA"))
        }
    }

    @Test
    fun replacedAndDeletedPhotos() {
        val store = store()
        val file = store.save(PlatePhoto("ABC1234", true, 1, jpeg))!!
        store.replace(file, PlatePhoto("ABC1234", true, 2, byteArrayOf(1)))
        assertEquals(2, store.load(file)!!.wallMillis)
        store.delete(file.name)
        assertFalse(file.exists())
        assertNull(store.load(file))
    }

    /** 歷史紀錄的清單用小圖，不必解密整張照片 */
    @Test
    fun thumbnailIsKeptWithItsPhoto() {
        val file = store().save(PlatePhoto("ABC1234", true, 1, jpeg), "THUMB-DATA".toByteArray())!!
        assertArrayEquals("THUMB-DATA".toByteArray(), store().loadThumbnail(file))
        file.parentFile!!.listFiles()!!.forEach {
            assertFalse(String(it.readBytes(), Charsets.ISO_8859_1).contains("THUMB-DATA"))
        }
    }

    /** 舊版存的照片沒有小圖 */
    @Test
    fun photoWithoutThumbnailHasNone() {
        assertNull(store().loadThumbnail(store().save(PlatePhoto("ABC1234", true, 1, jpeg))!!))
    }

    /** 刪照片時小圖要一起刪，不可留下車牌 */
    @Test
    fun deletingPhotoRemovesThumbnail() {
        val file = store().save(PlatePhoto("ABC1234", false, 1, jpeg), byteArrayOf(1))!!
        store().delete(file.name)
        assertEquals(0, file.parentFile!!.list()!!.size)
    }
}
