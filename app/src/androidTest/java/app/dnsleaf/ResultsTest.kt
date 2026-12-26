package app.dnsleaf

import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ResultsTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val context = runner.targetContext
    private val store = Store.get(context)
    private fun tree(view: View): List<View> = if (view is ViewGroup)
        listOf(view) + (0 until view.childCount).flatMap { tree(view.getChildAt(it)) }
    else listOf(view)
    private fun views() = WindowInspector.getGlobalWindowViews().flatMap { tree(it) }
    private fun label(text: String) = views().filterIsInstance<TextView>().last { it.text.toString() == text }
    private fun step(action: () -> Unit) {
        runner.runOnMainSync { action() }
        runner.waitForIdleSync()
    }
    private fun start(): Main {
        val intent = Intent(context, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return (runner.startActivitySync(intent) as Main).also { runner.waitForIdleSync() }
    }

    @Test fun selectionStaysVisibleAcrossTwoHundredResults() {
        val first = start()
        val rows = List(200) { Finding("tracking-$it.example", "建议拦截", "测试用域名 · 模拟分析结果") }
        val one = rows.first().domain
        val last = rows.last().domain
        step { label("AI 分析").performClick() }
        val began = CountDownLatch(1)
        val finish = CountDownLatch(1)
        step {
            ManualAnalysis.launch(first) {
                began.countDown()
                check(finish.await(12, TimeUnit.SECONDS))
                Report("模拟分析", emptyMap(), Analysis(rows, emptyList(), false))
            }
        }
        assertTrue(began.await(5, TimeUnit.SECONDS))
        step { first.finishAndRemoveTask() }
        assertTrue(ManualAnalysis.running)
        finish.countDown()
        val completed = CountDownLatch(1)
        step {
            if (!ManualAnalysis.running) completed.countDown()
            else ManualAnalysis.onChange = { completed.countDown() }
        }
        assertTrue(completed.await(5, TimeUnit.SECONDS))
        val saved = context.getSharedPreferences("last-analysis", 0).getString("result", null)
        assertEquals(200, Report.decode(requireNotNull(saved)).result.rows.size)
        val activity = start()
        step { label("AI 分析").performClick() }
        fun list() = views().filterIsInstance<ListView>().single()
        fun position(): Int {
            val action = label("拦截所选域名")
            assertTrue(action.isShown)
            val xy = IntArray(2)
            action.getLocationOnScreen(xy)
            assertTrue(xy[1] >= 0 && xy[1] + action.height <= activity.window.decorView.height)
            return xy[1]
        }
        var top = -1
        step {
            assertFalse(label("拦截所选域名").isEnabled)
            top = position()
            label(one).performClick()
            assertTrue(label("已选 1 项").isShown)
            list().setSelection(199)
        }
        step {
            assertEquals(top, position())
            assertFalse((label(last) as CheckBox).isChecked)
            label(last).performClick()
            assertTrue(label("已选 2 项").isShown)
            list().setSelection(0)
        }
        step {
            assertTrue((label(one) as CheckBox).isChecked)
            assertEquals(top, position())
            label(one).performClick()
            assertTrue(label("已选 1 项").isShown)
            label(one).performClick()
        }
        File(context.filesDir, "selection.png").outputStream().use {
            runner.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        step { label("拦截所选域名").performClick() }
        step { label("取消").performClick() }
        step {
            assertTrue(label("已选 2 项").isShown)
            label("拦截所选域名").performClick()
        }
        step { label("添加").performClick() }
        step {
            val saved = store.rules.entries.filter { it.host.startsWith("tracking-") }
            assertEquals(setOf(one, last), saved.map { it.host }.toSet())
            saved.forEach {
                assertTrue(it.deny && it.enabled)
                store.update(it, null)
            }
            activity.finish()
            ManualAnalysis.clear(context)
        }
    }

    @Test fun repeatedQueriesOfferAppDetailsWithoutReplacingRuleEditing() {
        val host = "repeat-test.example"
        val now = System.currentTimeMillis()
        val source = context.packageManager.getApplicationInfo("app.dnsleaf.test", 0)
        repeat(3) { store.record(Lookup(now, host, source.uid, 1, true, 3)) }
        store.finishBatch()
        val activity = start()
        val action = "本页 3 次 · 应用信息 ›"
        var target: Intent? = null
        val monitor = object : android.app.Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): android.app.Instrumentation.ActivityResult? {
                if (intent.action != android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS) return null
                target = intent
                return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
            }
        }
        runner.addMonitor(monitor)
        try {
            step { label("查询日志").performClick() }
            for (i in 1..50) {
                var loaded = false
                step { loaded = views().filterIsInstance<TextView>().any { it.text == action && it.isShown } }
                if (loaded) break
                Thread.sleep(80)
            }
            File(context.filesDir, "repeat.png").outputStream().use {
                runner.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            step {
                assertEquals(1, views().filterIsInstance<TextView>().count { it.text == action && it.isShown })
                label(action).performClick()
                assertEquals("package:app.dnsleaf.test", target?.dataString)
                val list = views().filterIsInstance<ListView>().single()
                list.performItemClick(list.getChildAt(0), 0, 0)
            }
            step {
                assertTrue(views().filterIsInstance<EditText>().any { it.text.toString() == host })
                label("取消").performClick()
            }
        } finally {
            runner.removeMonitor(monitor)
            step { activity.finish() }
            store.writableDatabase.delete("requests", "host=?", arrayOf(host))
        }
    }

    @Test fun togglingRulesPreservesOrder() {
        val a = Rule("a.rules.example")
        val b = Rule("b.rules.example")
        store.update(null, a)
        store.update(null, b)
        try {
            store.update(a, a.copy(enabled = false))
            assertEquals(listOf(b, a.copy(enabled = false)), store.rules.entries.take(2))
            assertFalse(store.rules.blocks(a.host) { emptyList() })
        } finally {
            store.update(a.copy(enabled = false), null)
            store.update(b, null)
        }
    }

    @Test fun limitIsSharedAndAppliesToQuery() {
        val activity = start()
        try {
            step { label("查询日志").performClick() }
            step { label("最新 200 条 ▾").performClick() }
            step {
                views().filterIsInstance<EditText>().single { it.hint == "日志条数" }.setText("250")
                label("应用").performClick()
            }
            step { label("分析日志").performClick() }
            step { assertTrue(label("最新 250 条 ▾").isShown) }
            val now = System.currentTimeMillis()
            repeat(260) { store.record(Lookup(now, "limit-$it.example", 10101, 1, false, 0)) }
            store.finishBatch()
            val latch = CountDownLatch(1)
            var records = emptyList<Lookup>()
            store.load("limit-", false) { records = it.rows; latch.countDown() }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            assertEquals(250, records.size)
            assertEquals("limit-259.example", records.first().host)
        } finally {
            store.writableDatabase.delete("requests", "host LIKE ?", arrayOf("limit-%.example"))
            store.logLimit = 200
            step { activity.finish() }
        }
    }
}
