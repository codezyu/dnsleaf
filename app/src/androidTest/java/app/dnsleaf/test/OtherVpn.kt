package app.dnsleaf.test

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.os.ParcelFileDescriptor

// Runs under the test APK's own UID, outside instrumentation. The emulator grants
// consent to both packages before testing transfer of the system VPN slot.
class SwitchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(VpnService.prepare(this) == null)
        startService(Intent(this, OtherVpn::class.java))
    }
}

class OtherVpn : VpnService() {
    private var device: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        device = Builder().setSession("Handover test")
            .addAddress("10.233.16.1", 32)
            .addRoute("10.233.16.2", 32)
            .establish()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        device?.close()
        super.onDestroy()
    }
}
