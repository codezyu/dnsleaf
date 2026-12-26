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
        instrumentation.runOnMainSync {
            ctx.startService(Intent(ctx, LeafVpn::class.java).setAction(LeafVpn.ACTION_STOP))
            main.finish()
        }
    }
}
