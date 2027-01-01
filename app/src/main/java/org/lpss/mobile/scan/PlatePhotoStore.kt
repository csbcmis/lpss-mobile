package org.lpss.mobile.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.data.EncryptedFile
import org.lpss.mobile.plate.PlateBox
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID

/** 一塊車牌在某一幀的樣子。[image] 是整張畫面，影片重播不留、太舊的丟掉（null）。 */
class PlateShot(val image: Bitmap?, val box: PlateBox, val thumb: Bitmap, val wallMillis: Long)

/** 一張供人工核對的照片，連同車牌與時間一起存。[jpeg] 已標出車牌。 */
class PlatePhoto(val plate: String, val confirmed: Boolean, val wallMillis: Long, val jpeg: ByteArray)

/**
 * 一次盤查的照片，**加密**存在 App 內，相簿看不到，**App 移除就會一起刪掉**。
 * 檔名用亂數，不含車牌。有檔案 IO，要在背景執行緒呼叫；失敗只記 log，不中斷盤查。
 */
class PlatePhotoStore(private val folder: File, private val open: (File) -> EncryptedFile = { EncryptedFile(it) }) {

    /** 存一張新照片，失敗回傳 null。[thumbnail] 是歷史紀錄清單用的小圖。 */
    fun save(photo: PlatePhoto, thumbnail: ByteArray? = null): File? {
        val file = File(folder, "${UUID.randomUUID()}.bin")
        if (!write(file, photo)) return null
        if (thumbnail != null) writeEncrypted(thumbnailOf(file), thumbnail)
        return file
    }

    /** [photo] 的小圖；舊版存的沒有，回傳 null。 */
    fun loadThumbnail(photo: File): ByteArray? = readEncrypted(thumbnailOf(photo))

    /** 換成更清楚的照片。 */
    fun replace(file: File, photo: PlatePhoto) {
        write(file, photo)
    }

    /** 刪掉這次盤查存的照片（待確認的車牌後來又讀到）。 */
    fun delete(name: String) {
        val file = File(folder, name)
        thumbnailOf(file).delete()
        if (file.delete()) Log.i(TAG, "照片已刪除：${file.name}") else Log.w(TAG, "刪除照片失敗：${file.name}")
    }

    /** 檔案不在或解不開回傳 null。 */
    fun load(file: File): PlatePhoto? = readEncrypted(file)?.let { plain ->
        try {
            DataInputStream(ByteArrayInputStream(plain)).use {
                PlatePhoto(it.readUTF(), it.readBoolean(), it.readLong(), it.readBytes())
            }
        } catch (e: IOException) {
            Log.e(TAG, "照片格式不對：${file.name}", e)
            null
        }
    }

    private fun write(file: File, photo: PlatePhoto): Boolean {
        val plain = ByteArrayOutputStream()
        DataOutputStream(plain).use {
            it.writeUTF(photo.plate)
            it.writeBoolean(photo.confirmed)
            it.writeLong(photo.wallMillis)
            it.write(photo.jpeg)
        }
        return writeEncrypted(file, plain.toByteArray()).also {
            if (it) Log.i(TAG, "照片已存：${file.name}（${photo.jpeg.size / 1024} KB）")
        }
    }

    private fun thumbnailOf(photo: File) = File(photo.parentFile, "${photo.nameWithoutExtension}.thumb")

    private fun readEncrypted(file: File): ByteArray? = try {
        open(file).load()
    } catch (e: IOException) {
        Log.e(TAG, "讀取照片失敗：${file.name}", e)
        null
    } catch (e: GeneralSecurityException) {
        Log.e(TAG, "解密照片失敗：${file.name}", e)
        null
    }

    private fun writeEncrypted(file: File, plain: ByteArray): Boolean = try {
        folder.mkdirs()
        open(file).save(plain)
        true
    } catch (e: IOException) {
        Log.e(TAG, "存照片失敗：${file.name}", e)
        false
    } catch (e: GeneralSecurityException) {
        Log.e(TAG, "加密照片失敗：${file.name}", e)
        false
    }
}

/** 整張畫面加紅框標出車牌，壓成 JPEG；影片重播沒有留畫面，回傳 null。 */
fun PlateShot.toPhoto(plate: String, confirmed: Boolean): PlatePhoto? {
    val image = image ?: return null
    val marked = image.copy(Bitmap.Config.ARGB_8888, true)
    val paint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.RED
    }
    // 框往外擴，不壓到車牌的字
    val pad = 10f
    Canvas(marked).drawRect(box.left - pad, box.top - pad, box.right + pad, box.bottom + pad, paint)
    val jpeg = ByteArrayOutputStream().also { marked.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    marked.recycle()
    return PlatePhoto(plate, confirmed, wallMillis, jpeg)
}

/** 只留最近 [limit] 幀的畫面，回傳其他要丟掉的幀。[frames] 是每張照片的拍攝時間，同一幀的多台共用一張畫面。 */
internal fun framesToDrop(frames: Collection<Long>, limit: Int): Set<Long> =
    frames.distinct().sortedDescending().drop(limit).toSet()
