package org.lpss.mobile.query

import org.lpss.mobile.data.EncryptedFile
import org.json.JSONException
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.Reader
import java.security.GeneralSecurityException

/** 手機上的一份資料。[savedAt] 是下載時間（毫秒）。 */
data class Saved<T>(val savedAt: Long, val items: List<T>)

/** 一種查詢資料（車證或承攬商）的加密存檔：下載時間＋後端回的原始 JSON，每次整份取代。 */
class QueryStore<T>(private val file: EncryptedFile, private val parse: (Reader) -> List<T>) {

    /** 邊收 [json] 邊解析、邊存。中斷或內容不完整時丟例外，手機上仍是舊的那份。 */
    @Throws(IOException::class, GeneralSecurityException::class, JSONException::class)
    fun save(savedAt: Long, json: InputStream): Saved<T> = file.write { out ->
        DataOutputStream(out).writeLong(savedAt)
        Saved(savedAt, parse(CopyingStream(json, out).reader()))
    }

    /** 還沒存過回傳 null；檔案損壞、被改過或金鑰不符時丟例外。 */
    @Throws(IOException::class, GeneralSecurityException::class, JSONException::class)
    fun load(): Saved<T>? = file.read { Saved(DataInputStream(it).readLong(), parse(it.reader())) }

    /** 讀到的內容同時寫進 [copy]。 */
    private class CopyingStream(source: InputStream, private val copy: OutputStream) : FilterInputStream(source) {
        override fun read(): Int = super.read().also { if (it >= 0) copy.write(it) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) copy.write(b, off, it) }
    }
}
