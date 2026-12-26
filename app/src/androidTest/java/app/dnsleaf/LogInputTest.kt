package app.dnsleaf

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class LogInputTest {
    @Test fun groupsQueriesButKeepsAppTypeTimeAndLocalDecisions() {
        val logs = LogInput.from(listOf(
            Lookup(4000, "TEST.example.", 81, 1, true, 3),
            Lookup(2000, "test.example", 81, 28, false, 3),
            Lookup(1000, "test.example", 82, 1, false, 0),
            Lookup(5000, "other.example", -1, 65, false, -1),
            Lookup(4000, "1.0.0.127.in-addr.arpa", 81, 1, false, 0)
        )) { uid ->
            if (uid < 0) Origin(emptyList(), "UID -1")
            else Origin(listOf("private.package.$uid"), "应用 $uid")
        }
        assertEquals(4, logs.count)
        assertEquals(listOf("test.example", "other.example"), logs.names)
        val payload = JSONArray(logs.json())
        assertFalse(payload.toString().contains("private.package"))
        assertEquals(3, payload.getJSONObject(0).getInt("查询次数"))
        val sources = payload.getJSONObject(0).getJSONArray("来源")
        assertEquals(2, sources.length())
        val app = sources.getJSONObject(0)
        assertEquals("应用 81", app.getString("应用"))
        assertNotEquals(app.getString("最早"), app.getString("最近"))
        assertEquals(1, app.getJSONObject("类型").getInt("AAAA"))
        assertEquals(1, app.getJSONObject("结果").getInt("本地拦截"))
        assertEquals(1, app.getJSONObject("结果").getInt("上游 NXDOMAIN"))
        assertEquals("来源未知", logs.domains.last().apps.single().label)
    }

    @Test fun promptDefaultsAndOverrides() {
        assertEquals(Analyst.DEFAULT_PROMPT, Analyst.prompt(null))
        assertEquals(Analyst.DEFAULT_PROMPT, Analyst.prompt("  "))
        assertTrue(Analyst.DEFAULT_PROMPT.contains("日志"))
        assertEquals("我的提示词", Analyst.prompt("我的提示词"))
    }
}
