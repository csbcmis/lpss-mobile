package org.lpss.mobile.data.repository

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import org.lpss.mobile.TAG
import org.lpss.mobile.data.repository.PhotoRepository
import org.lpss.mobile.scan.PlatePhoto
import org.lpss.mobile.scan.PlatePhotoStore
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

class PhotoRepository @Inject constructor(private val app: Application) {
    fun store(folder: File) = PlatePhotoStore(folder)

    /** 讀清單上的照片；要在背景執行緒呼叫。 */
    fun loadPhoto(file: File): PlatePhoto? = PlatePhotoStore(file.parentFile!!).load(file)

    /** 歷史紀錄清單的小圖；要在背景執行緒呼叫。 */
    fun loadThumbnail(photo: File): Bitmap? =
        PlatePhotoStore(photo.parentFile!!).loadThumbnail(photo)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    /**
     * 把一張照片存到相簿，回傳存放位置，失敗回傳 null。
     * 相簿裡的**沒有加密**，也不會自動刪除，所以只在使用者按下時存；檔名不含車號。
     */
    suspend fun saveToAlbum(file: File): String? = withContext(Dispatchers.IO) {
        val photo = loadPhoto(file) ?: return@withContext null
        val resolver = app.contentResolver
        val name = "LPSS_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(photo.wallMillis)) + ".jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "$ALBUM_DIR/")
            // 寫完才讓相簿看到
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        var uri: Uri? = null
        try {
            uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("相簿不接受新檔案")
            (resolver.openOutputStream(uri) ?: throw IOException("相簿檔案打不開")).use { it.write(photo.jpeg) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            Log.i(TAG, "照片已存到相簿：$ALBUM_DIR/$name")
            ALBUM_DIR
        } catch (e: Exception) {
            Log.e(TAG, "存到相簿失敗：$name", e)
            uri?.let { resolver.delete(it, null, null) }
            null
        }
    }

    private companion object {
        /** 使用者按「存到相簿」的照片存放位置 */
        const val ALBUM_DIR = "Pictures/LPSS"
    }
}
