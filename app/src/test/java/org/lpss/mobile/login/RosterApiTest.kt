package org.lpss.mobile.login

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RosterApiTest {

    /** 後端 `GET api/app/users` 的格式；角色目前用不到，略過 */
    @Test
    fun parsesUsersFromServer() {
        val json = """[{"empId":"A00001","name":"王小明","cardId":"04A1B2C3","roles":["Admin"]},
            {"empId":"A00002","name":"陳大文","cardId":"11223344","roles":["SecurityOfficer"]}]"""
        assertEquals(
            listOf(Employee("A00001", "王小明", "04A1B2C3"), Employee("A00002", "陳大文", "11223344")),
            parseEmployees(json),
        )
    }

    /** 空名單不可接受：存下去所有人都不能登入 */
    @Test
    fun emptyListIsRejected() {
        assertThrows(JSONException::class.java) { parseEmployees("[]") }
    }

    /** 連到別的東西（例如登入頁的 HTML）或缺欄位時要失敗，不可存成名單 */
    @Test
    fun unexpectedContentIsRejected() {
        assertThrows(JSONException::class.java) { parseEmployees("<html></html>") }
        assertThrows(JSONException::class.java) { parseEmployees("""[{"empId":"A00001"}]""") }
    }
}
