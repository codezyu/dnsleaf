package app.dnsleaf

import android.app.ActivityManager
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.Switch
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class RecentsTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val ctx = runner.targetContext

    private fun children(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { children(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun step(block: () -> Unit) {
        runner.runOnMainSync { block() }
        runner.waitForIdleSync()
    }

    private fun text(value: String) = WindowInspector.getGlobalWindowViews()
        .flatMap(::children).last { it.text.toString() == value }

    private fun open(): Main {
        val main = runner.startActivitySync(Intent(ctx, Main::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as Main
        runner.waitForIdleSync()
        step { text("设置").performClick() }
        step { text("后台运行").performClick() }
        return main
    }

    private fun checkState(activity: Main, hidden: Boolean) {
        step {
            val task = ctx.getSystemService(ActivityManager::class.java).appTasks
                .map { it.taskInfo }.first { it.taskId == activity.taskId }
            assertEquals(hidden, task.baseIntent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS != 0)
            assertEquals(hidden, (text("隐藏最近任务卡片") as Switch).isChecked)
        }
    }

    private fun close(activity: Main) {
        step { text("关闭").performClick() }
        step { activity.finishAndRemoveTask() }
    }

    @Test fun hiddenFlagFollowsTheSavedSwitchAcrossNewTasks() {
        val initial = open()
        checkState(initial, false)
        step { text("隐藏最近任务卡片").performClick() }
        checkState(initial, true)
        close(initial)

        val restored = open()
        checkState(restored, true)
        step { text("隐藏最近任务卡片").performClick() }
        checkState(restored, false)
        close(restored)
    }
}
