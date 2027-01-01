package org.lpss.mobile.query

import java.time.LocalDate

enum class PermitStatus { VALID, EXPIRED, NOT_FOUND }

data class PermitCheck(val status: PermitStatus, val certificates: List<Certificate>)

/** 局部索引只能判斷已查過的車號，未載入和查無必須分開。 */
class PermitIndex private constructor(
    private val byPlate: Map<String, List<Certificate>>,
    private val loaded: Set<String>?,
) {
    constructor(certificates: List<Certificate>, loaded: Set<String>? = null) :
        this(certificates.groupBy { normalise(it.plate) }, loaded)

    /** 單次新增車號時只讀新車號，原本給畫面和歷史紀錄使用的索引保持不變。 */
    internal fun merge(extra: PermitIndex): PermitIndex {
        val keys = requireNotNull(extra.loaded)
        return PermitIndex((byPlate - keys) + extra.byPlate, requireNotNull(loaded) + keys)
    }

    fun check(plate: String, today: LocalDate): PermitCheck? {
        val key = normalise(plate).ifEmpty { return null }
        if (loaded != null && key !in loaded) return null
        val found = byPlate[key].orEmpty().sortedBy { it.isExpired(today) }
        val status = when {
            found.isEmpty() -> PermitStatus.NOT_FOUND
            found.first().isExpired(today) -> PermitStatus.EXPIRED
            else -> PermitStatus.VALID
        }
        return PermitCheck(status, found)
    }
}
