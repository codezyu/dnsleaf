package app.dnsleaf

import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class SmokeTest {
    @Test fun launchAndStartLocalVpn() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val store = Store.get(ctx)
        val rule = Rule("test.dnsleaf.invalid")
        store.update(null, rule)
        assertEquals(rule, store.rules.match(rule.host, emptyList()))
        assertNull(VpnService.prepare(ctx))
        val main = instrumentation.startActivitySync(Intent(ctx, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            assertFalse(main.isFinishing)
            ctx.startForegroundService(Intent(ctx, LeafVpn::class.java))
        }
        for (i in 1..60) {
            if (LeafVpn.state == LeafVpn.ON) break
            SystemClock.sleep(100)
        }
        assertEquals(LeafVpn.ON, LeafVpn.state)
        instrumentation.runOnMainSync { main.finishAndRemoveTask() }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(600)
        assertEquals(LeafVpn.ON, LeafVpn.state)
        // Test from a separate UID, after the activity's task has been removed.
        fun expectBlocked() {
            val fd = instrumentation.uiAutomation.executeShellCommand("sh /data/local/tmp/baleen-probe.sh")
            val reply = android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
            assertTrue("No DNS response after task removal", reply.size >= 12)
            assertEquals(3, reply[3].toInt() and 15)
        }
        expectBlocked()

        // Wake a reader interrupted mid-read and verify a new TUN serves DNS.
        fun reader() = Thread.getAllStackTraces().keys.firstOrNull { it.name == "leaf-dns" && it.isAlive }
        val original = requireNotNull(reader())
        original.interrupt()
        instrumentation.uiAutomation.executeShellCommand("sh /data/local/tmp/baleen-probe.sh").let {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { stream -> stream.readBytes() }
        }
        for (i in 1..80) {
            if (reader() != null && reader() !== original && LeafVpn.state == LeafVpn.ON) break
            SystemClock.sleep(100)
        }
        assertNotSame(original, requireNotNull(reader()))
        assertTrue((ctx.applicationContext as Baleen).wanted)
        expectBlocked()
        instrumentation.runOnMainSync {
            ctx.startService(Intent(ctx, LeafVpn::class.java).setAction(LeafVpn.ACTION_STOP))
        }
        for (i in 1..40) {
            if (LeafVpn.state == LeafVpn.OFF) break
            SystemClock.sleep(100)
        }
        assertFalse((ctx.applicationContext as Baleen).wanted)
        instrumentation.runOnMainSync { (ctx.applicationContext as Baleen).restoreProtection() }
        SystemClock.sleep(1600)
        assertEquals(LeafVpn.OFF, LeafVpn.state)
    }
}
