package app.dnsleaf

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/** Keep the user's choice independent of the activity and of any particular TUN descriptor. */
class Baleen : Application() {
    private val prefs by lazy { getSharedPreferences("vpn", MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())
    private val recover = Runnable { restoreProtection() }
    internal var starting = false
    internal var wanted: Boolean
        get() = prefs.getBoolean("wanted", false)
        set(value) {
            if (!value) main.removeCallbacks(recover)
            prefs.edit().putBoolean("wanted", value).apply()
        }

    override fun onCreate() {
        super.onCreate()
        // A sticky service restart can already be in flight. Give it the first chance.
        main.post(recover)
    }

    internal fun restoreProtection() {
        if (!wanted || starting || LeafVpn.state != LeafVpn.OFF) return
        starting = true
        try {
            startForegroundService(Intent(this, LeafVpn::class.java).setAction(LeafVpn.RESTORE))
        } catch (_: IllegalStateException) {
            // Android may disallow a background foreground-service start. Retry on foreground entry.
            starting = false
        } catch (_: SecurityException) {
            starting = false
        }
    }

    internal fun serviceEnded() {
        starting = false
        if (wanted) main.postDelayed(recover, 1200L)
    }
}

/** Mirror Jiumi's process entry points, without starting a VPN that the user stopped. */
class RestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED || intent.action == Intent.ACTION_BOOT_COMPLETED) {
            (context.applicationContext as Baleen).restoreProtection()
        }
    }
}
