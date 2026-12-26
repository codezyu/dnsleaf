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
        val query = byteArrayOf(0x12,0x34,1,0,0,1,0,0,0,0,0,0) +
            "\u0004test\u0007dnsleaf\u0007invalid\u0000".toByteArray() + byteArrayOf(0,1,0,1)
        val pipes = instrumentation.uiAutomation.executeShellCommandRw("timeout 3 nc -u 10.215.173.2 53")
        val reply = android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use { out ->
            out.write(query)
            out.flush()
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pipes[0]).use { it.readBytes() }
        }
        assertTrue("No DNS response after task removal", reply.size >= 12)
        assertEquals(3, reply[3].toInt() and 15)
        instrumentation.runOnMainSync {
            ctx.startService(Intent(ctx, LeafVpn::class.java).setAction(LeafVpn.ACTION_STOP))

        }
    }
}
