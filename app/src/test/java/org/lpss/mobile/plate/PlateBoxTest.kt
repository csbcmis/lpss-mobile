package org.lpss.mobile.plate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateBoxTest {

    private fun readable(l: Int, t: Int, r: Int, b: Int) = PlateBox(l, t, r, b).isReadable(1440, 1342)

    /** 完整且夠大的車牌：要讀 */
    @Test
    fun isReadable_acceptsCompletePlate() = assertTrue(readable(100, 100, 300, 180))

    /** 貼到畫面邊緣：可能只拍到一半：不讀 */
    @Test
    fun isReadable_rejectsPlateTouchingFrameEdge() {
        assertFalse(readable(0, 100, 200, 180))
        assertFalse(readable(100, 0, 300, 80))
        assertFalse(readable(1240, 100, 1440, 180))
        assertFalse(readable(100, 1262, 300, 1342))
    }

    /** 字高不到25像素：不讀 */
    @Test
    fun isReadable_rejectsSmallCharacters() {
        assertFalse(readable(100, 100, 200, 141)) // 41 × 0.6 = 24.6
        assertTrue(readable(100, 100, 200, 142))  // 42 × 0.6 = 25.2
    }

    /** 形狀不像車牌：不讀 */
    @Test
    fun isReadable_rejectsUnlikelyShape() {
        assertFalse(readable(100, 100, 180, 200)) // 太瘦高
        assertFalse(readable(100, 100, 600, 200)) // 太扁長
    }

    /** iou：相同為1：不重疊為0 */
    @Test
    fun iou_isOneForSameAndZeroForDisjoint() {
        val a = PlateBox(0, 0, 100, 50)
        assertEquals(1f, a.iou(a), 1e-6f)
        assertEquals(0f, a.iou(PlateBox(200, 0, 300, 50)), 1e-6f)
        assertEquals(1f / 3, a.iou(PlateBox(50, 0, 150, 50)), 1e-6f)
    }

    /** 模型輸出還原成原圖座標：只留信心夠的 */
    @Test
    fun letterboxParse_restoresCoordinatesAndFiltersConfidence() {
        // 1440×1342 縮到 416：比例 416/1440，寬滿版、上下各補 (416 - 388) / 2 = 14
        val lb = Letterbox(1440, 1342, 416)
        val s = 416f / 1440
        val row = floatArrayOf(144 * s, 134 * s + lb.padY, 432 * s, 268 * s + lb.padY, 0.9f, 0f)
        val low = floatArrayOf(0f, 0f, 50f, 30f, 0.1f, 0f)
        assertEquals(listOf(PlateBox(144, 134, 432, 268)), lb.parse(row + low, 0.25f))
        assertEquals(14, lb.padY)
        assertEquals(0, lb.padX)
    }
}
