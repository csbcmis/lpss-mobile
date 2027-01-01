package org.lpss.mobile.login

import org.json.JSONArray
import org.json.JSONException

/** 解析後端 `GET api/app/users`。空名單或缺欄位丟 [JSONException]，不可以拿去取代手機上的名單。 */
@Throws(JSONException::class)
fun parseEmployees(json: String): List<Employee> {
    val array = JSONArray(json)
    if (array.length() == 0) throw JSONException("名單是空的")
    return List(array.length()) { i ->
        array.getJSONObject(i).run { Employee(getString("empId"), getString("name"), getString("cardId")) }
    }
}
