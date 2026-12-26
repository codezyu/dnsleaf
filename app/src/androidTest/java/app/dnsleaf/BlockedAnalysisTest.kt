package app.dnsleaf

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class BlockedAnalysisTest {
    @Test fun allAnalysisPathsFilterBeforeLimitAndKeepAppExceptions() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = Store.get(ctx)
        val db = store.writableDatabase
        val now = System.currentTimeMillis()
        val suffix = Rule("filter.example", suffix = true)
        val exception = Rule("allowed.filter.example", deny = false)
        val scoped = Rule("scoped.example", pkg = ctx.packageName)
        val oldLimit = store.logLimit
        fun record(host: String, blocked: Boolean = false, uid: Int = -1) {
            db.execSQL("INSERT INTO requests VALUES(?,?,?,1,?,3)", arrayOf(now,host,uid,if (blocked) 1 else 0))
        }
        try {
            store.update(null, suffix)
            store.update(null, exception)
            store.update(null, scoped)
            store.logLimit = 1
            record("historical.example", blocked = true)
            record("ads.filter.example")
            record(scoped.host, uid = ctx.applicationInfo.uid)
            assertNull(analyzeDiff(store, now) { error("Should not contact the model") })
            record(exception.host)
            record(scoped.host)
            record("recent.filter.example")
            record("old-rule.example", blocked = true)
            assertEquals(listOf(scoped.host), store.analysisRows(".example", 1).map { it.host })
            assertEquals(listOf(exception.host), store.unseen(now).map { it.host })
            val all = store.analysisRows(".example", -1)
            assertEquals(setOf(exception.host, scoped.host), all.map { it.host }.toSet())
            assertEquals(2, all.size)
            assertEquals(-1, all.single { it.host == scoped.host }.uid)
            assertTrue(all.all { it.code == 3 && !it.denied })
        } finally {
            store.logLimit = oldLimit
            listOf(suffix, exception, scoped).forEach { store.update(it, null) }
            db.delete("requests", "t=? AND host LIKE ?", arrayOf(now.toString(), "%.example"))
        }
    }
}
