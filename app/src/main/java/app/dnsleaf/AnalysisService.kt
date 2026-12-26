package app.dnsleaf

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

internal data class Report(
    val title: String,
    val summaries: Map<String, String>,
    val result: Analysis
) {
    fun encode(): String = JSONObject().put("title", title)
        .put("summaries", JSONObject(summaries))
        .put("searched", result.searched)
        .put("rows", JSONArray(result.rows.map { listOf(it.domain, it.action, it.reason) }))
        .put("sources", JSONArray(result.sources.map { listOf(it.title, it.url) })).toString()

    companion object {
        fun decode(raw: String): Report {
            val json = JSONObject(raw)
            val labels = json.getJSONObject("summaries")
            val rows = json.getJSONArray("rows")
            val links = json.getJSONArray("sources")
            val result = Analysis(
                List(rows.length()) {
                    val row = rows.getJSONArray(it)
                    Finding(row.getString(0), row.getString(1), row.getString(2))
                },
                List(links.length()) {
                    val item = links.getJSONArray(it)
                    Source(item.getString(0), item.getString(1))
                },
                json.getBoolean("searched")
            )
            return Report(json.getString("title"), labels.keys().asSequence().associateWith { labels.getString(it) }, result)
        }
    }
}

// A request can only be submitted from a user action. Keep the API key out of intents
// and never replay a paid request if Android restarts the process.
internal object ManualAnalysis {
    private var pending: (() -> Report)? = null
    var running = false
        private set
    var report: Report? = null
        private set
    var failure = ""
        private set
    var onChange: (() -> Unit)? = null

    private fun cache(ctx: Context) = ctx.getSharedPreferences("last-analysis", Context.MODE_PRIVATE)

    fun restore(context: Context) {
        if (!running && report == null && failure.isEmpty()) {
            cache(context).getString("result", null)?.let { report = Report.decode(it) }
        }
    }

    fun clear(context: Context) {
        failure = ""
        report = null
        cache(context).edit().remove("result").apply()
    }

    fun launch(context: Context, work: () -> Report) {
        if (running) return
        pending = work
        running = true
        clear(context)
        try {
            context.startForegroundService(Intent(context, AnalysisService::class.java))
        } catch (e: RuntimeException) {
            pending = null
            running = false
            failure = "无法启动后台分析，请回到应用后再试"
        }
        onChange?.invoke()
    }

    fun take() = pending.also { pending = null }

    fun complete(ctx: Context, outcome: Result<Report>) {
        running = false
        report = outcome.getOrNull()
        report?.let { cache(ctx).edit().putString("result", it.encode()).apply() }
        failure = when (val error = outcome.exceptionOrNull()) {
            null -> ""
            is IllegalStateException -> error.message ?: "未获得模型回复"
            is java.net.SocketTimeoutException -> "请求超时，请检查服务端用量"
            is java.io.IOException -> "无法连接所选服务，请检查网络"
            else -> "无法解析模型回复，请调整提示词或重试"
        }
        onChange?.invoke()
    }
}

class AnalysisService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val work = ManualAnalysis.take()
        if (work == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("analysis", "AI 分析", NotificationManager.IMPORTANCE_LOW))
        val open = Intent(this, Main::class.java).setAction(OPEN_ANALYSIS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(this, "analysis").setSmallIcon(R.drawable.whale_mask)
            .setContentTitle(getString(R.string.app_name) + " · 正在分析日志")
            .setContentText("可切换应用，完成后在「AI 分析」查看结果")
            .setContentIntent(tap).setOngoing(true).build()
        startForeground(8, notification)
        thread(name = "manual-analysis") {
            val outcome = runCatching(work)
            Handler(Looper.getMainLooper()).post {
                ManualAnalysis.complete(this, outcome)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    companion object { const val OPEN_ANALYSIS = "app.dnsleaf.OPEN_ANALYSIS" }
}
