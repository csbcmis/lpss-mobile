package org.lpss.mobile.query

import org.json.JSONException
import org.json.JSONObject
import java.io.Reader
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * 一張車證，欄位意義同後端。沒有的欄位是空字串。
 * 姓名與身分證號在後端就遮掉了。
 */
data class Certificate(
    val plate: String,
    /** 機車、汽車；公務車與貴賓車沒有，是空字串 */
    val vehicleType: String,
    val personType: String,
    /** 工號，或只留末 4 碼的身分證號 */
    val personId: String,
    val name: String,
    val unit: String,
    val employment: String,
    val permitNo: String,
    val year: String,
    val startDate: String,
    val endDate: String,
    /** 到期日 yyyy-MM-dd，空字串＝不過期。規則在後端 */
    val expiry: String,
    val remark: String,
) {
    /** 用今天判斷，不是下載那天：資料可能是好幾天前下載的。 */
    fun isExpired(today: LocalDate): Boolean = parseDate(expiry)?.isBefore(today) == true
}

/** 黑名單的禁止期間；[end] 空字串＝沒有期限。 */
data class Ban(val start: String, val end: String) {
    /** 期間內。起日、迄日看不懂就當作已經開始、仍在禁止中。 */
    fun isActive(today: LocalDate): Boolean = !isUpcoming(today) && parseDate(end)?.isBefore(today) != true

    /** 還沒開始 */
    fun isUpcoming(today: LocalDate): Boolean = parseDate(start)?.isAfter(today) == true
}

/** 一位承攬商人員，欄位意義同後端。 */
data class Contractor(
    val personId: String,
    val name: String,
    val vendor: String,
    /** 長約、臨時 */
    val kind: String,
    val employment: String,
    val contractEnd: String,
    val applyStart: String,
    val applyEnd: String,
    val bans: List<Ban>,
)

/** 解析後端 `GET api/app/certificates`；空的、不完整或缺欄位丟 [JSONException]。 */
@Throws(JSONException::class)
fun parseCertificates(json: Reader): List<Certificate> = mapObjects(json) { share -> toCertificate(share) }

/** 欄位名稱同後端 `GET api/app/certificates`。 */
internal fun JSONObject.toCertificate(share: (String) -> String = { it }) = Certificate(
    plate = getString("plate"),
    vehicleType = share(getString("vehicleType")),
    personType = share(getString("personType")),
    personId = getString("personId"),
    name = getString("name"),
    unit = share(getString("unit")),
    employment = share(getString("employment")),
    permitNo = getString("permitNo"),
    year = share(getString("year")),
    startDate = share(getString("startDate")),
    endDate = share(getString("endDate")),
    expiry = share(getString("expiry")),
    remark = share(getString("remark")),
)

/** [toCertificate] 的反向。 */
internal fun Certificate.toJson(): JSONObject = JSONObject()
    .put("plate", plate)
    .put("vehicleType", vehicleType)
    .put("personType", personType)
    .put("personId", personId)
    .put("name", name)
    .put("unit", unit)
    .put("employment", employment)
    .put("permitNo", permitNo)
    .put("year", year)
    .put("startDate", startDate)
    .put("endDate", endDate)
    .put("expiry", expiry)
    .put("remark", remark)

/** 解析後端 `GET api/app/contractors`；空的、不完整或缺欄位丟 [JSONException]。 */
@Throws(JSONException::class)
fun parseContractors(json: Reader): List<Contractor> = mapObjects(json) { share ->
    val bans = getJSONArray("bans")
    Contractor(
        personId = getString("personId"),
        name = getString("name"),
        vendor = share(getString("vendor")),
        kind = share(getString("kind")),
        employment = share(getString("employment")),
        contractEnd = share(getString("contractEnd")),
        applyStart = share(getString("applyStart")),
        applyEnd = share(getString("applyEnd")),
        bans = List(bans.length()) { i -> bans.getJSONObject(i).run { Ban(getString("start"), getString("end")) } },
    )
}

/** 車號、車證號、工號、身分證末 4 碼任一個部分符合就列出；車號符合的在前，再依車號由大到小。 */
fun searchCertificates(all: List<Certificate>, input: String): List<Certificate> {
    val key = normalise(input)
    val (byPlate, others) = all.filter { contains(it.plate, key) || contains(it.permitNo, key) || matchesPerson(it.personId, input) }
        .sortedByDescending { it.plate }
        .partition { contains(it.plate, key) }
    return byPlate + others
}

/** 用身分證號末 4 碼（或其中幾碼）查。 */
fun searchContractors(all: List<Contractor>, input: String): List<Contractor> =
    all.filter { matchesPerson(it.personId, input) }.sortedByDescending { it.personId }

/** 資料更新後，[old] 在新資料裡的那一筆；不在了或分不出是哪一筆回傳 null，不可顯示成別人的。 */
internal fun List<Certificate>.latestOf(old: Certificate): Certificate? =
    find { it == old } ?: filter {
        it.plate == old.plate && it.permitNo == old.permitNo && it.personId == old.personId && it.personType == old.personType
    }.singleOrNull()

internal fun List<Contractor>.latestOf(old: Contractor): Contractor? =
    find { it == old } ?: filter {
        it.personId == old.personId && it.name == old.name && it.vendor == old.vendor && it.kind == old.kind
    }.singleOrNull()

/** 比對車號、車證號：去掉符號、不分大小寫、I/1 與 O/0 相同（同後端）。 */
internal fun normalise(value: String) =
    value.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT).replace('I', '1').replace('O', '0')

private fun contains(value: String, key: String) = key.isNotEmpty() && normalise(value).contains(key)

/** 身分證號在手機上只有末 4 碼，輸入整個號碼時用它的末 4 碼比。 */
private fun matchesPerson(personId: String, input: String): Boolean {
    val wanted = input.filter { it.isLetterOrDigit() }
    if (wanted.isEmpty()) return false
    val key = if (personId.startsWith(MASK) && wanted.length == FULL_ID_LENGTH) wanted.takeLast(VISIBLE_ID_LENGTH) else wanted
    return personId.contains(key, ignoreCase = true)
}

private fun parseDate(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (_: DateTimeParseException) {
    null
}

/**
 * 從 [json] 一筆一筆讀出、解析、轉換，不把整份放在記憶體：資料量大時整份放會記憶體不足。
 * [convert] 的 share 讓內容相同的文字（單位、廠商、空白欄位等）共用同一個物件。
 */
private fun <T> mapObjects(json: Reader, convert: JSONObject.(share: (String) -> String) -> T): List<T> {
    val input = json.buffered()
    val shared = HashMap<String, String>()
    val share = { value: String -> shared.getOrPut(value) { value } }
    if (input.nextNonBlank() != '['.code) throw JSONException("不是陣列")
    val result = ArrayList<T>()
    val text = StringBuilder()
    do {
        input.readObject(text)
        result += JSONObject(text.toString()).convert(share)
        val separator = input.nextNonBlank()
        if (separator != ','.code && separator != ']'.code) throw JSONException("資料不完整")
    } while (separator == ','.code)
    if (input.nextNonBlank() != -1) throw JSONException("結尾有多的內容")
    return result
}

/** 下一個不是空白的字元；沒有了回傳 -1。 */
private fun Reader.nextNonBlank(): Int {
    var char = read()
    while (char != -1 && char.toChar().isWhitespace()) char = read()
    return char
}

/** 把下一個 `{…}` 的原文讀進 [text]。 */
private fun Reader.readObject(text: StringBuilder) {
    text.setLength(0)
    var char = nextNonBlank()
    if (char != '{'.code) throw JSONException("資料是空的，或不是物件")
    var depth = 0
    var inString = false
    var escaped = false
    while (true) {
        if (char == -1) throw JSONException("資料不完整")
        val c = char.toChar()
        text.append(c)
        when {
            escaped -> escaped = false
            inString -> if (c == '\\') escaped = true else if (c == '"') inString = false
            c == '"' -> inString = true
            c == '{' -> depth++
            c == '}' -> if (--depth == 0) return
        }
        char = read()
    }
}

private const val MASK = '*'
private const val FULL_ID_LENGTH = 10
private const val VISIBLE_ID_LENGTH = 4
