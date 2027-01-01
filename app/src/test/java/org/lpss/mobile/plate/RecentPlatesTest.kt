package org.lpss.mobile.plate

import org.junit.Assert.assertEquals
import org.junit.Test

/** 找出剛才看過、只差一個字的車號，用來判斷查無車證的讀值是不是誤讀。 */
class RecentPlatesTest {
    private val recent = RecentPlates()

    @Test
    fun findsPlateDifferingByOneCharacter() {
        // 同一塊車牌 1.7 秒後把 J 看成 3（車號為示意）
        recent.seen("KLJ0001", 22_101)
        assertEquals(listOf("KLJ0001"), recent.similar("KL30001", 23_845))
    }

    @Test
    fun ignoresSamePlateAndDifferentCars() {
        recent.seen("KLJ0001", 1_000)
        assertEquals(emptyList<String>(), recent.similar("KLJ0001", 1_500))
        assertEquals(emptyList<String>(), recent.similar("KL30002", 1_500)) // 差兩個字
        assertEquals(emptyList<String>(), recent.similar("KLJ000", 1_500)) // 長度不同
    }

    @Test
    fun forgetsPlatesNotSeenRecently() {
        recent.seen("KLJ0001", 1_000)
        assertEquals(listOf("KLJ0001"), recent.similar("KL30001", 4_000))
        assertEquals(emptyList<String>(), recent.similar("KL30001", 4_001))
        // 一直對著同一台，時間要跟著更新
        recent.seen("KLJ0001", 9_000)
        assertEquals(listOf("KLJ0001"), recent.similar("KL30001", 10_000))
    }
}
