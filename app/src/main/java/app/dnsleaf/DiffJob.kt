package app.dnsleaf

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

internal object DiffSchedule {
    private const val ID = 1512
    private const val PERIOD = 15L * 60 * 1000

    fun configure(ctx: Context, enabled: Boolean, deep: Boolean) {
        val prefs = ctx.getSharedPreferences("analysis", Context.MODE_PRIVATE)
        val scheduler = ctx.getSystemService(JobScheduler::class.java)
        if (!enabled) {
            if (prefs.contains("since")) {
                scheduler.cancel(ID)
                prefs.edit().remove("since").remove("lastCheck").apply()
            }
            return
        }
        if (scheduler.getPendingJob(ID) == null) {
            val info = JobInfo.Builder(ID, ComponentName(ctx, DiffJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIOD, JobInfo.getMinFlexMillis())
                .setPersisted(true)
                .build()
            check(scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS) { "系统未能安排定时分析" }
        }
        prefs.edit().putLong("since", prefs.getLong("since", System.currentTimeMillis()))
            .putBoolean("scheduledDeep", deep).apply()
    }
}

internal fun analyzeDiff(store: Store, since: Long, analyze: (LogInput) -> Report): Report? {
    val rows = store.unseen(since)
    val input = LogInput.from(rows, store::origin)
    if (input.count == 0) return null
    val report = analyze(input)
    store.markAnalyzed(input, report.result)
    return report
}

class DiffJob : JobService() {
    private val handler = Handler(Looper.getMainLooper())
    private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val prefs = getSharedPreferences("analysis", MODE_PRIVATE)
        val since = prefs.getLong("since", 0)
        if (since == 0L || ManualAnalysis.running || worker != null) return false
        val deep = prefs.getBoolean("scheduledDeep", false)
        worker = thread(name = "dns-diff") {
            val result = runCatching {
                val store = Store.get(this)
                analyzeDiff(store, since) { logs ->
                    val keys = Keys(this)
                    val key = keys.read(if (deep) "deep" else "go")
                    check(key.isNotBlank()) { "请在 AI 设置中填写密钥" }
                    val prompt = Analyst.prompt(prefs.getString("prompt", null))
                    val model = keys.model
                    val analysis = Analyst.run(deep, logs, key, model, prompt)
                    check(!Thread.currentThread().isInterrupted && prefs.getLong("since", 0) == since)
                    Report(if (deep) "DeepSeek" else "OpenCode Go · $model",
                        logs.domains.associate { it.domain to it.summary }, analysis)
                }
            }
            val task = Thread.currentThread()
            handler.post {
                if (worker !== task) return@post
                worker = null
                if (prefs.getLong("since", 0) == since) {
                    val report = result.getOrNull()
                    val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                    val note = when {
                        result.isFailure -> "分析失败，保留待分析记录"
                        report == null -> "无新增域名"
                        else -> "已分析 ${report.result.rows.size} 个域名"
                    }
                    val editor = prefs.edit().putString("lastCheck", "$time · $note")
                    if (report != null) editor.putString("lastDiff", report.encode()).putString("diffTime", time)
                    editor.apply()
                }
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        worker = null
        return false
    }
}
