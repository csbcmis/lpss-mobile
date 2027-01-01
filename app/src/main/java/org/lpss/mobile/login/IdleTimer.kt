package org.lpss.mobile.login

/**
 * 閒置自動登出的計時：前景 30 分鐘沒有動作、或在背景滿 5 分鐘就該登出。
 * 時間由外面傳入（毫秒，要用不受改時間影響、睡眠時也會走的時鐘）。
 */
class IdleTimer(now: Long) {
    private var lastActive = now
    private var backgroundSince: Long? = null

    /** 碰螢幕，或讀到車牌（邊走邊盤查不會碰螢幕）。 */
    fun onActivity(now: Long) {
        lastActive = now
    }

    fun onBackground(now: Long) {
        backgroundSince = now
    }

    fun onForeground(now: Long) {
        backgroundSince = null
        lastActive = now
    }

    fun isExpired(now: Long): Boolean =
        backgroundSince?.let { now - it >= BACKGROUND_LIMIT_MS } ?: (now - lastActive >= FOREGROUND_LIMIT_MS)

    private companion object {
        const val FOREGROUND_LIMIT_MS = 30 * 60_000L
        const val BACKGROUND_LIMIT_MS = 5 * 60_000L
    }
}
