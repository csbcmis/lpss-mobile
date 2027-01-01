package org.lpss.mobile.login

import org.lpss.mobile.data.EncryptedFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.Locale

/** 可以登入 App 的人。[cardId] 是識別證卡號（見 [cardIdOf]），沒有卡號為空字串。 */
data class Employee(val empId: String, val name: String, val cardId: String)

/** 手機上的人員名單。[savedAt] 是下載時間（毫秒）。 */
data class Roster(val savedAt: Long, val employees: List<Employee>) {

    /** 依卡號找人；空白卡號一律找不到，否則會對到名單上沒有卡號的人。 */
    fun findByCard(cardId: String): Employee? = find(cardId) { it.cardId }

    fun findByEmpId(empId: String): Employee? = find(empId) { it.empId }

    /** 後端的固定長度欄位可能補空白，兩邊都去頭尾空白再比，不分大小寫。 */
    private fun find(value: String, field: (Employee) -> String): Employee? {
        val wanted = value.trim()
        if (wanted.isEmpty()) return null
        return employees.firstOrNull { field(it).trim().equals(wanted, ignoreCase = true) }
    }
}

/** NFC 卡片序號 → 卡號：大寫十六進位、位元組順序不反轉。 */
fun cardIdOf(uid: ByteArray): String = uid.joinToString("") { String.format(Locale.ROOT, "%02X", it) }

/** 人員名單的加密存檔。每次存檔整份取代，已經沒有權限的人不會留在手機上。 */
class EmployeeStore(private val file: EncryptedFile) {

    @Throws(IOException::class, GeneralSecurityException::class)
    fun save(roster: Roster) {
        val plain = ByteArrayOutputStream()
        DataOutputStream(plain).use { out ->
            out.writeLong(roster.savedAt)
            out.writeInt(roster.employees.size)
            roster.employees.forEach {
                out.writeUTF(it.empId)
                out.writeUTF(it.name)
                out.writeUTF(it.cardId)
            }
        }
        file.save(plain.toByteArray())
    }

    /** 還沒存過回傳 null；檔案損壞、被改過或金鑰不符時丟例外。 */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun load(): Roster? {
        val plain = file.load() ?: return null
        return DataInputStream(ByteArrayInputStream(plain)).use { data ->
            val savedAt = data.readLong()
            Roster(savedAt, List(data.readInt()) { Employee(data.readUTF(), data.readUTF(), data.readUTF()) })
        }
    }
}
