package org.lpss.mobile.core.database

import android.content.Context
import org.lpss.mobile.data.EncryptedFile
import java.io.File
import java.security.GeneralSecurityException
import java.security.SecureRandom

/** 只在背景建立資料庫時呼叫。沿用 Android Keystore 保護隨機密碼，遺失時不可覆寫既有資料庫。 */
internal object DatabaseKeyManager {
    @Synchronized
    fun password(context: Context, name: String): ByteArray {
        val file = EncryptedFile(File(context.noBackupFilesDir, "$name.key"))
        val saved = file.load()
        if (saved != null && saved.size == 32) return saved
        if (saved != null || context.getDatabasePath(name).exists()) throw GeneralSecurityException("資料庫金鑰無法使用")
        return ByteArray(32).also { SecureRandom().nextBytes(it); file.save(it) }
    }
}
