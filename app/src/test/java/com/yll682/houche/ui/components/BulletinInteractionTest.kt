package com.yll682.houche.ui.components

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** 用真实触摸和逐帧时钟验证横幅，主动关闭只能提交，不能误触撤销。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp", application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class BulletinInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val center = BulletinCenter()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private val message = "已切换到福州市"
    private var committed = 0
    private var restored = 0
    private val host get() = compose.onNodeWithTag("bulletin-host")
    private val undo get() = compose.onNodeWithText("撤销")

    @After fun clear() {
        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            center.dismiss()
        }
    }

    @Test fun `向左拖过百分之四十五关闭且只提交一次`() {
        show()
        drag(-0.60f)
        assertDismissedOnce()
        advanceTime(240)
        compose.onNodeWithText(message).assertDoesNotExist()
        assertDismissedOnce()
    }

    @Test fun `向右拖过百分之四十五也能关闭`() {
        show()
        drag(0.60f)
        assertDismissedOnce()
        advanceTime(240)
        compose.onNodeWithText(message).assertDoesNotExist()
    }

    @Test fun `连续多帧慢拖超过阈值始终跟手并关闭`() {
        show()
        val before = compose.onNodeWithText(message).fetchSemanticsNode().boundsInRoot
        val width = host.fetchSemanticsNode().boundsInRoot.width
        host.performTouchInput { down(Offset(this.width * 0.9f, height / 2f)) }
        for (step in 1..6) {
            host.performTouchInput {
                moveTo(Offset(this.width * (0.9f - step * 0.1f), height / 2f), 120)
            }
            advanceTime(16)
            val dragged = compose.onNodeWithText(message).fetchSemanticsNode().boundsInRoot
            assertEquals("第 $step 帧不能因横幅自身平移丢失拖动距离", before.left - width * step * 0.1f, dragged.left, 1f)
        }
        host.performTouchInput { advanceEventTime(200); up() }
        compose.waitForIdle()
        assertDismissedOnce()
    }

    @Test fun `未过阈值回弹到原位且不关闭或撤销`() {
        show()
        val before = compose.onNodeWithText(message).fetchSemanticsNode().boundsInRoot
        host.performTouchInput {
            val start = Offset(width * 0.8f, height / 2f)
            down(start)
            moveTo(start - Offset(width * 0.30f, 0f), 300)
        }
        compose.waitForIdle()
        val dragged = compose.onNodeWithText(message).fetchSemanticsNode().boundsInRoot
        assertTrue("横幅跟随横向手指移动", dragged.left < before.left - 20f)
        host.performTouchInput { advanceEventTime(200); up() }
        advanceTime(240)
        val after = compose.onNodeWithText(message).fetchSemanticsNode().boundsInRoot
        assertEquals("不足阈值回到起点", before.left, after.left, 1f)
        assertEquals(before.top, after.top, 1f)
        compose.runOnIdle {
            assertNotNull(center.current)
            assertEquals(0, committed)
            assertEquals(0, restored)
        }
    }

    @Test fun `越过阈值后退回百分之四十四不关闭`() {
        show()
        host.performTouchInput {
            val start = Offset(width * 0.9f, height / 2f)
            down(start)
            moveTo(start - Offset(width * 0.46f, 0f), 180)
            moveTo(start - Offset(width * 0.44f, 0f), 180)
            advanceEventTime(200)
            up()
        }
        advanceTime(240)
        compose.runOnIdle {
            assertNotNull(center.current)
            assertEquals(0, committed)
            assertEquals(0, restored)
        }
    }

    @Test fun `拖过阈值但手势被取消仍回弹`() {
        show()
        val before = compose.onNodeWithText(message).fetchSemanticsNode().boundsInRoot
        host.performTouchInput {
            val start = Offset(width * 0.9f, height / 2f)
            down(start)
            moveTo(start - Offset(width * 0.60f, 0f), 180)
            cancel()
        }
        advanceTime(240)
        assertEquals(before.left, compose.onNodeWithText(message).fetchSemanticsNode().boundsInRoot.left, 1f)
        compose.runOnIdle {
            assertNotNull(center.current)
            assertEquals(0, committed)
            assertEquals(0, restored)
        }
    }

    @Test fun `短距离向左快速甩动也能主动关闭`() {
        show()
        host.performTouchInput {
            val start = Offset(width * 0.85f, height / 2f)
            down(start)
            moveTo(start - Offset(width * 0.08f, 0f), 4)
            moveTo(start - Offset(width * 0.16f, 0f), 4)
            moveTo(start - Offset(width * 0.24f, 0f), 4)
            moveTo(start - Offset(width * 0.32f, 0f), 4)
            up()
        }
        assertDismissedOnce()
    }

    @Test fun `垂直拖动交给内容滚动且保留横幅`() {
        val scroll = ScrollState(0)
        show(scroll)
        host.performTouchInput {
            down(center)
            moveBy(Offset(0f, -60f), 100)
            moveBy(Offset(0f, -60f), 100)
            up()
        }
        advanceTime(240)
        compose.runOnIdle {
            assertTrue("垂直滚动由内容获得", scroll.value > 0)
            assertNotNull(center.current)
            assertEquals(0, committed)
            assertEquals(0, restored)
        }
    }

    @Test fun `独立覆盖层里纵向占优的斜拖不能关闭横幅`() {
        show()
        host.performTouchInput {
            val start = Offset(width * 0.9f, height / 2f)
            down(start)
            moveTo(start - Offset(width * 0.6f, width * 0.8f), 240)
            advanceEventTime(200)
            up()
        }
        advanceTime(240)
        assertStillVisible()
    }

    @Test fun `先越过纵向阈值后再横移也不能抢走已归内容的手势`() {
        show()
        host.performTouchInput {
            val start = Offset(width * 0.9f, height / 2f)
            down(start)
            moveTo(start - Offset(width * 0.01f, width * 0.2f), 120)
        }
        advanceTime(16)
        host.performTouchInput {
            val start = Offset(width * 0.9f, height / 2f)
            moveTo(start - Offset(width * 0.6f, width * 0.25f), 240)
            advanceEventTime(200)
            up()
        }
        advanceTime(240)
        assertStillVisible()
    }

    @Test fun `退场开始和中途保持文本按钮状态与排版并在定长退场后移除`() {
        show()
        val beforeText = textLayout(message)
        val beforeUndo = textLayout("撤销")
        undo.assertIsEnabled()
        compose.runOnUiThread { center.dismiss() }
        advanceTime(32)
        assertSameContent(beforeText, beforeUndo)
        advanceTime(80)
        assertSameContent(beforeText, beforeUndo)
        advanceTime(144)
        // 动画结束后再推进一个清理帧，AnimatedVisibility 才移除语义节点。
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.onNodeWithText(message).assertDoesNotExist()
        undo.assertDoesNotExist()
        assertDismissedOnce()
    }

    @Test fun `撤销按钮仍可恢复且不会提交`() {
        show()
        undo.performClick()
        compose.runOnIdle {
            assertNull(center.current)
            assertEquals(1, restored)
            assertEquals(0, committed)
        }
        advanceTime(4_000)
        compose.runOnIdle {
            assertEquals(1, restored)
            assertEquals(0, committed)
        }
    }

    @Test fun `无障碍关闭动作主动提交一次并保留退场期间样式`() {
        show()
        val beforeText = textLayout(message)
        val beforeUndo = textLayout("撤销")
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss) { assertTrue(it()) }
        advanceTime(32)
        assertSameContent(beforeText, beforeUndo)
        assertDismissedOnce()
    }

    @Test fun `新横幅打断旧退场后使用新内容原位显示并能独立撤销`() {
        show()
        drag(-0.60f)
        advanceTime(32)
        var nextRestored = 0
        compose.runOnUiThread { center.show("已切换到泉州市", undo = { nextRestored++ }) }
        advanceTime(260)
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.onNodeWithText("已切换到泉州市").assertIsDisplayed()
        undo.assertIsEnabled().performClick()
        compose.runOnIdle {
            assertNull(center.current)
            assertEquals(1, nextRestored)
            assertEquals(1, committed)
            assertEquals(0, restored)
        }
    }

    private fun show(scroll: ScrollState? = null) {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            center.show(message, undo = { restored++ }, commit = { committed++ })
        }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalAccessibilityManager provides null) {
                MaterialTheme {
                    if (scroll == null) {
                        Box(Modifier.fillMaxSize()) {
                            BulletinHost(
                                center,
                                Modifier.align(Alignment.BottomCenter).padding(12.dp).testTag("bulletin-host"),
                                elapsedRealtime = { compose.mainClock.currentTime }
                            )
                        }
                    } else {
                        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                            Spacer(Modifier.height(300.dp))
                            BulletinHost(
                                center, Modifier.testTag("bulletin-host"),
                                elapsedRealtime = { compose.mainClock.currentTime }
                            )
                            Spacer(Modifier.height(1_000.dp))
                        }
                    }
                }
            }
        }
        advanceTime(260)
        compose.onNodeWithText(message).assertIsDisplayed()
    }

    private fun drag(fraction: Float) {
        host.performTouchInput {
            val start = Offset(width * if (fraction < 0f) 0.9f else 0.1f, height / 2f)
            down(start)
            moveTo(start + Offset(width * fraction, 0f), 240)
            advanceEventTime(200)
            up()
        }
        compose.waitForIdle()
    }

    private fun assertDismissedOnce() {
        compose.runOnIdle {
            assertNull(center.current)
            assertEquals("主动关闭只触发一次提交", 1, committed)
            assertEquals("主动关闭不能撤销换城", 0, restored)
        }
    }

    private fun assertStillVisible() {
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.runOnIdle {
            assertNotNull(center.current)
            assertEquals(0, committed)
            assertEquals(0, restored)
        }
    }

    private fun textLayout(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    private fun assertSameContent(beforeText: TextLayoutResult, beforeUndo: TextLayoutResult) {
        compose.onNodeWithText(message).assertExists()
        undo.assertIsEnabled()
        listOf(beforeText to textLayout(message), beforeUndo to textLayout("撤销")).forEach { (before, after) ->
            assertEquals(before.layoutInput.text, after.layoutInput.text)
            assertEquals("退场不得更换字色与样式", before.layoutInput.style, after.layoutInput.style)
            assertEquals("退场不得重排文字", before.size, after.size)
        }
    }

    private fun advanceTime(millis: Long) {
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }
}
