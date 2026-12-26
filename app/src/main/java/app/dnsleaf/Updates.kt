package app.dnsleaf

import android.app.Activity
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

private const val REPOSITORY = "codezyu/dnsleaf"
private const val RELEASES = "https://github.com/$REPOSITORY/releases"
private const val MIME = "application/vnd.android.package-archive"

internal data class Release(val tag: String, val notes: String, val hasApk: Boolean) {
    val direct = "$RELEASES/download/$tag/Baleen.apk"
    val fast = "https://gh-proxy.com/$direct"
    val page = "$RELEASES/tag/$tag"

    fun newerThan(installed: String): Boolean {
        val next = version(tag)
        val current = version(installed)
        for (i in next.indices) {
            if (next[i] != current[i]) return next[i] > current[i]
        }
        return false
    }

    companion object {
        private fun version(text: String): List<Int> {
            val parts = text.removePrefix("v").split('.').map(String::toInt)
            require(parts.size == 3)
            return parts
        }

        fun parse(data: JSONObject): Release {
            val tag = data.getString("tag_name")
            version(tag)
            val assets = data.optJSONArray("assets")
            val ready = (0 until (assets?.length() ?: 0)).any {
                val asset = assets?.optJSONObject(it)
                asset?.optString("name") == "Baleen.apk" && asset.optString("state") == "uploaded"
            }
            val raw = if (data.isNull("body")) "" else data.getString("body")
            val notes = raw.substringAfter("<!-- /dnsleaf-downloads -->").trim()
            return Release(tag, notes, ready)
        }
    }
}

internal class Updates(private val host: Activity) {
    val installed = host.packageManager.getPackageInfo(host.packageName, 0).versionName.orEmpty()
    private val downloads = host.getSystemService(DownloadManager::class.java)
    private val prefs = host.getSharedPreferences("release-download", 0)
    private val main = Handler(Looper.getMainLooper())
    private var checking = false
    private var resumed = false
    private var reading = false
    private val poll = Runnable { readDownload() }
    private val id get() = prefs.getLong("id", -1L)

    private fun notice(text: String) = Toast.makeText(host, text, Toast.LENGTH_LONG).show()

    fun check(done: (Release?) -> Unit): Boolean {
        if (checking) { notice("正在检查更新"); return false }
        if (id >= 0) { notice("正在下载，可在通知栏查看进度"); return false }
        checking = true
        thread(name = "release-check") {
            val release = runCatching {
                val url = URL("https://api.github.com/repos/$REPOSITORY/releases/latest")
                val connection = url.openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 8000
                    connection.readTimeout = 12000
                    connection.setRequestProperty("User-Agent", "Baleen-Android/$installed")
                    connection.inputStream.bufferedReader().use { Release.parse(JSONObject(it.readText())) }
                } finally { connection.disconnect() }
            }.getOrNull()
            main.post {
                checking = false
                if (!host.isFinishing && !host.isDestroyed) done(release)
            }
        }
        return true
    }

    fun download(release: Release, accelerated: Boolean) {
        if (id >= 0 || !release.hasApk || !release.newerThan(installed)) return
        val url = if (accelerated) release.fast else release.direct
        val requestId = runCatching {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle("Baleen ${release.tag}")
                .setMimeType(MIME)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                    "Baleen-${release.tag}-${System.currentTimeMillis()}.apk")
            downloads.enqueue(request)
        }.getOrElse {
            notice("无法开始下载，请检查系统下载管理器")
            return
        }
        prefs.edit().putLong("id", requestId).apply()
        notice("正在下载 ${release.tag}，可在通知栏查看进度")
        readDownload()
    }

    fun resume() {
        resumed = true
        readDownload()
    }

    fun pause() {
        resumed = false
        main.removeCallbacks(poll)
    }

    // Observe only a download that the user previously requested. No release lookup here.
    private fun readDownload() {
        val pending = id
        if (!resumed || reading || pending < 0) return
        reading = true
        thread(name = "release-progress") {
            val state = runCatching {
                downloads.query(DownloadManager.Query().setFilterById(pending))?.use { c ->
                    if (c.moveToFirst()) c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else null
                }
            }.getOrNull()
            main.post {
                reading = false
                if (!resumed || host.isFinishing || host.isDestroyed || pending != id) return@post
                when (state) {
                    DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PENDING, DownloadManager.STATUS_PAUSED ->
                        main.postDelayed(poll, 1000)
                    DownloadManager.STATUS_SUCCESSFUL -> install(pending)
                    else -> {
                        prefs.edit().clear().apply()
                        notice("下载失败或已取消，请重新选择下载方式")
                    }
                }
            }
        }
    }

    private fun install(pending: Long) {
        if (!host.packageManager.canRequestPackageInstalls() && !prefs.getBoolean("asked", false)) {
            prefs.edit().putBoolean("asked", true).apply()
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${host.packageName}"))
            notice("请允许蓝鲸安装应用，返回后由系统确认安装")
            if (runCatching { host.startActivity(intent) }.isSuccess) return
        }
        prefs.edit().clear().apply()
        runCatching {
            val uri = requireNotNull(downloads.getUriForDownloadedFile(pending))
            host.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { notice("请到系统下载目录打开已下载的安装包") }
    }
}
