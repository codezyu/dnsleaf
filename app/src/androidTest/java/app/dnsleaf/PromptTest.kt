package app.dnsleaf

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class PromptTest {
    private fun descendants(view: View): List<View> {
        if (view !is ViewGroup) return listOf(view)
        return (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) }
    }
    private fun views() = WindowInspector.getGlobalWindowViews().flatMap { descendants(it) }
    private fun click(text: String) = views().filterIsInstance<TextView>().last { it.text.toString() == text }.performClick()

    @Test fun editablePrompt() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val phase = InstrumentationRegistry.getArguments().getString("promptPhase") ?: return
        val activity = instrumentation.startActivitySync(Intent(ctx, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync { click("AI 分析") }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync { click("AI 设置") }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            val prompt = views().filterIsInstance<EditText>().last { it.hint?.toString() == "输入你的分析要求" }
            val sample = "只检查是否有广告追踪行为，列出证据。"
            if (phase == "write") prompt.setText(sample) else {
                assertEquals(sample, prompt.text.toString())
                click("恢复默认提示词")
                assertEquals(Analyst.DEFAULT_PROMPT, prompt.text.toString())
            }
            click("保存")
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync { activity.finish() }
    }
}
