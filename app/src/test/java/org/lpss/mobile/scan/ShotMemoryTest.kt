package org.lpss.mobile.scan

import org.junit.Assert.assertEquals
import org.junit.Test

class ShotMemoryTest {

    /** 讀值一直跳時每種讀值都留一張整張畫面，只能留最近幾幀，否則記憶體會一直長 */
    @Test
    fun onlyRecentFramesKeepTheirImage() {
        assertEquals(setOf(1L, 2L), framesToDrop(listOf(3, 1, 4, 2, 5), limit = 3))
        assertEquals(emptySet<Long>(), framesToDrop(listOf(1, 2, 3), limit = 3))
    }

    /** 同一幀的多台共用一張畫面，只算一張 */
    @Test
    fun platesInSameFrameShareOneImage() {
        assertEquals(emptySet<Long>(), framesToDrop(listOf(1, 1, 1, 2, 2), limit = 2))
    }
}
