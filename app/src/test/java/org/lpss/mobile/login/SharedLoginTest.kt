package org.lpss.mobile.login

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 沒有 NFC 的手機用的共用帳密。 */
class SharedLoginTest {
    private val shared = SharedLogin("guard", "Pass-123")

    @Test
    fun acceptsConfiguredAccount() {
        assertEquals("guard", shared.find("guard", "Pass-123")?.empId)
        // 手機鍵盤常自動補空白、把第一個字變大寫，只放寬帳號
        assertNotNull(shared.find(" Guard ", "Pass-123"))
    }

    @Test
    fun rejectsWrongAccountOrPassword() {
        assertNull(shared.find("other", "Pass-123"))
        assertNull(shared.find("guard", "pass-123"))
        assertNull(shared.find("guard", "Pass-123 "))
        assertNull(shared.find("guard", ""))
    }

    @Test
    fun rejectsEverythingWhenNotConfigured() {
        for (login in listOf(SharedLogin("", ""), SharedLogin("guard", ""), SharedLogin("", "Pass-123"))) {
            assertNull(login.find(login.account, login.password))
        }
    }
}
