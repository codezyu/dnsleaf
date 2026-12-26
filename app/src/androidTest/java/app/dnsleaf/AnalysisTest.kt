package app.dnsleaf

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AnalysisTest {
    @Test fun onlySubmittedNamesAndRealSearchMetadata() {
        val data = JSONObject().put("content", """
            {"results":[{"domain":"track.example","action":"block","reason":"test"},
                        {"domain":"not-requested.example","action":"block"}]}
        """.trimIndent())
        val requested = listOf("track.example", "other.example")
        val noSearch = Analyst.parse(data, requested, null)
        assertFalse(noSearch.searched)
        assertEquals(requested, noSearch.rows.map { it.domain })
        assertEquals("待核实", noSearch.rows.last().action)
        val source = JSONObject().put("title","Source").put("url","https://example.org/")
        val call = JSONObject().put("status","completed").put("type","deepseek_web_search")
            .put("sources",JSONArray().put(source))
        data.put("server_tool_calls",JSONArray().put(JSONObject().put("calls",JSONArray().put(call))))
        val result = Analyst.parse(data, requested, data)
        assertTrue(result.searched)
        assertEquals("https://example.org/", result.sources.single().url)
    }

    @Test fun storeAndClearKey() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val keys = Keys(ctx)
        keys.save("test", "sample-test-value")
        assertEquals("sample-test-value", Keys(ctx).read("test"))
        keys.save("test", "")
        assertEquals("", keys.read("test"))
    }
}
