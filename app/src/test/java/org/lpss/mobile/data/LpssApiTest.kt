package org.lpss.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LpssApiTest {

    /** 憑證指紋：接受 openssl 印出的冒號格式與大小寫 */
    @Test
    fun certificateFingerprintsAreNormalized() {
        assertEquals(setOf("0AFF", "1B2C"), parseFingerprints(" 0a:ff , 1B2C,"))
        assertEquals(emptySet<String>(), parseFingerprints(""))
    }
}
