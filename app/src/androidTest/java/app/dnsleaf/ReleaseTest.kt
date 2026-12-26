package app.dnsleaf

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReleaseTest {
    @Test fun releaseRequiresNewerVersionAndBaleenAsset() {
        val json = JSONObject("""{
            "tag_name": "v0.10.2",
            "body": "<!-- dnsleaf-downloads -->links<!-- /dnsleaf-downloads -->更新说明",
            "assets": [{"name": "Baleen.apk", "state": "uploaded"}]
        }""")
        val release = Release.parse(json)
        assertEquals("更新说明", release.notes)
        assertTrue(release.newerThan("0.9.9"))
        assertFalse(release.newerThan("0.10.2"))
        assertFalse(release.newerThan("1.0.0"))
        assertTrue(release.hasApk)
        assertEquals("https://github.com/codezyu/dnsleaf/releases/download/v0.10.2/Baleen.apk", release.direct)
        assertEquals("https://gh-proxy.com/" + release.direct, release.fast)
        val file = json.getJSONArray("assets").getJSONObject(0)
        file.put("state","new")
        assertFalse(Release.parse(json).hasApk)
        file.put("state","uploaded").put("name","different.apk")
        assertFalse(Release.parse(json).hasApk)
    }
}
