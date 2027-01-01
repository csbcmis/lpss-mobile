package org.lpss.mobile.plate

/**
 * 車牌字串的正規化與格式判定。
 *
 * 與感知層 `perception/alpr/base.py`（`normalize_plate`、`_PATTERNS`）同一套規則，
 * 以 Kotlin 另外實作。兩邊規則要一致，改一邊要對照另一邊。
 */
object PlateFormat {

    /** 軍用牌的牌面前綴（`軍A99999`），正規化時只保留開頭的這一個字。 */
    const val MILITARY_PREFIX = "軍"

    private val nonAlphanumeric = Regex("[^A-Za-z0-9]")

    /**
     * 已知的台灣車牌格式加上軍用牌。**不要簡化成「一段英文＋一段數字」**：
     * `A9A999` 這種英數交錯的型式確實存在。感知層更新格式表時，這裡要同步。
     */
    private val patterns = listOf(
        "^軍[A-Z]\\d{5}$",       // 軍用牌
        "^[A-Z]{3}\\d{4}$",      // 汽車 2012 年起 AAA-1234
        "^\\d{3}[A-Z]{3}$",      // 機車 123-AAA
        "^[A-Z]{3}\\d{3}$",      // 機車 AAA-123
        "^[A-Z]{2}\\d{4}$",      // 汽車舊制 AA-1234
        "^\\d{4}[A-Z]{2}$",      // 汽車舊制 1234-AA
        "^[A-Z]\\d[A-Z]\\d{3}$", // 英數交錯
        "^\\d{4}[A-Z]\\d$",
        "^[A-Z]\\d{5}$",
        "^\\d[A-Z]{2}\\d{3}$",
        "^\\d[A-Z]\\d{4}$",
        "^\\d{3}[A-Z]{2}$",
        "^\\d{3}[A-Z]\\d$",
        "^[A-Z]{2}\\d{3}$",      // 機車舊制 AA-123
        "^[A-Z]\\d{4}$",
        "^[A-Z]{2}\\d{5}$",
    ).map(::Regex)

    private const val MIN_LEN = 5
    private const val MAX_LEN = 8

    /**
     * 把 OCR 原始輸出轉成可比對的標準形式：去除非英數、轉大寫、I→1、O→0（台灣車牌不用 I、O）。
     * 開頭的「軍」保留，其他位置的中文去掉。沒有可用內容回傳空字串。
     *
     * **只轉 I、O**：Q、D 是車牌合法字母，不可轉成 0。
     */
    fun normalize(text: String): String {
        val cleaned = nonAlphanumeric.replace(text, "").uppercase()
        if (cleaned.isEmpty()) return ""
        val prefix = if (text.trimStart().startsWith(MILITARY_PREFIX)) MILITARY_PREFIX else ""
        return prefix + cleaned.replace('I', '1').replace('O', '0')
    }

    /** 正規化後的牌號是否符合已知台灣車牌格式。 */
    fun isKnownFormat(plate: String): Boolean =
        plate.length in MIN_LEN..MAX_LEN && patterns.any { it.matches(plate) }

    /** 從 OCR 的各行文字挑出車牌候選：逐行正規化、只留符合格式的，保持順序並去重複。 */
    fun candidates(lines: List<String>): List<String> =
        lines.map(::normalize).filter(::isKnownFormat).distinct()
}
