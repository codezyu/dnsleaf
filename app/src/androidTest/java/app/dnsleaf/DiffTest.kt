package app.dnsleaf

import android.app.job.JobScheduler
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DiffTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = Store.get(ctx)

    @Test fun scheduleAndCancelWithoutModelCalls() {
        val jobs = ctx.getSystemService(JobScheduler::class.java)
        try {
            DiffSchedule.configure(ctx, true, true)
            val job = jobs.allPendingJobs.single { it.service.className == DiffJob::class.java.name }
            assertEquals(900000L, job.intervalMillis)
            assertTrue(job.isPeriodic)
        } finally {
            DiffSchedule.configure(ctx, false, true)
        }
        assertFalse(jobs.allPendingJobs.any { it.service.className == DiffJob::class.java.name })
    }

    @Test fun newAppOrDomainOnlyAndManualFullRead() {
        val since = System.currentTimeMillis()
        val db = store.writableDatabase
        val host = "delta.example"
        fun add(uid: Int, type: Int) {
            db.execSQL("INSERT INTO requests VALUES(?,?,?, ?,0,0)",arrayOf(since, host, uid, type))
        }
        var requests = 0
        fun fake(logs: LogInput): Report {
            requests++
            return Report("demo", emptyMap(),
                Analysis(logs.names.map { Finding(it, "待核实", "示例") }, emptyList(), false))
        }
        try {
            add(1001, 1)
            add(1001, 28)
            assertTrue(runCatching { analyzeDiff(store, since) { error("offline") } }.isFailure)
            assertEquals(2,store.unseen(since).size)
            assertNotNull(analyzeDiff(store, since, ::fake))
            add(1001, 1)
            assertNull(analyzeDiff(store, since, ::fake))
            assertEquals(1, requests)
            add(1002, 1)
            assertEquals(1002,store.unseen(since).single().uid)
            assertNotNull(analyzeDiff(store, since, ::fake))
            assertEquals(2, requests)
            val latch = CountDownLatch(1)
            var count = 0
            store.load("", false, -1) {
                count = it.rows.count { row -> row.host == host }
                latch.countDown()
            }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            assertEquals(4,count)
        } finally {
            db.delete("requests", "host=?", arrayOf(host))
            db.delete("analyzed", "host=?", arrayOf(host))
        }
    }
}
