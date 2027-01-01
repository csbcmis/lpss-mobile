package org.lpss.mobile.login

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleTimerTest {

    private val minute = 60_000L

    /** 前景 30 分鐘沒有動作才登出 */
    @Test
    fun expiresAfterThirtyMinutesInForeground() {
        val timer = IdleTimer(now = 0)
        assertFalse(timer.isExpired(30 * minute - 1))
        assertTrue(timer.isExpired(30 * minute))
    }

    /** 碰螢幕或讀到車牌就重新計時 */
    @Test
    fun activityRestartsTheTimer() {
        val timer = IdleTimer(now = 0)
        timer.onActivity(29 * minute)
        assertFalse(timer.isExpired(58 * minute))
        assertTrue(timer.isExpired(59 * minute))
    }

    /** 背景 5 分鐘就登出 */
    @Test
    fun expiresAfterFiveMinutesInBackground() {
        val timer = IdleTimer(now = 0)
        timer.onBackground(10 * minute)
        assertFalse(timer.isExpired(15 * minute - 1))
        assertTrue(timer.isExpired(15 * minute))
    }

    /** 背景不到 5 分鐘就回來：從回來時重新計時，不再用背景的 5 分鐘 */
    @Test
    fun returningInTimeRestartsForegroundTimer() {
        val timer = IdleTimer(now = 0)
        timer.onBackground(28 * minute)
        timer.onForeground(32 * minute)
        assertFalse(timer.isExpired(61 * minute))
        assertTrue(timer.isExpired(62 * minute))
    }
}
