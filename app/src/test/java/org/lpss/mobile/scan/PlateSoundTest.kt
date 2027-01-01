package org.lpss.mobile.scan

import org.lpss.mobile.query.PermitCheck
import org.lpss.mobile.query.PermitStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class PlateSoundTest {

    private fun sound(status: PermitStatus) = plateSound(PermitCheck(status, emptyList()))

    @Test
    fun missingPermitSoundsDifferent() {
        assertEquals(PlateSound.NO_PERMIT, sound(PermitStatus.NOT_FOUND))
        assertEquals(PlateSound.READ, sound(PermitStatus.VALID))
        assertEquals(PlateSound.READ, sound(PermitStatus.EXPIRED))
    }

    /** 手機上還沒有車證資料時，不可響成查無車證 */
    @Test
    fun noDataSoundsLikeRead() {
        assertEquals(PlateSound.READ, plateSound(null))
    }

    /** 「嘟嘟」是兩聲，中間要有靜音；「嗶」是一聲 */
    @Test
    fun missingPermitBeepsTwice() {
        assertEquals(1, pulses(PlateSound.READ.samples()))
        assertEquals(2, pulses(PlateSound.NO_PERMIT.samples()))
    }

    /** 數有幾段聲音：靜音超過 20 毫秒才算分開 */
    private fun pulses(samples: ShortArray): Int {
        var count = 0
        var silent = Int.MAX_VALUE
        for (s in samples) {
            if (s.toInt() == 0) { if (silent < Int.MAX_VALUE) silent++ } else {
                if (silent > SAMPLE_RATE / 50) count++
                silent = 0
            }
        }
        return count
    }
}
