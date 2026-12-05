package com.yll682.houche

import androidx.activity.BackEventCompat
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.yll682.houche.core.City
import com.yll682.houche.core.LineSummary
import com.yll682.houche.core.Station
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34],qualifiers="zh-rCN-w411dp-h891dp-xxhdpi")
class TelegramBackTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    private var lineRestLeft = 0f
    private var homeRestLeft = 0f
    private var stopRestLeft = 0f

    @Test fun rapidSecondGestureCannotPullCommittedLineBackOrLoseItsPop() {
        val navigation = openLine()
        val home = compose.runOnIdle { navigation.stack.first() }
        val committedAt = commitLineGesture()
        val beforeSecond = lineLeft()
        assertTrue("第一次提交后应已进入退场", beforeSecond > 0f)
        compose.runOnIdle { assertEquals(2, navigation.stack.size) }

        startGesture()
        compose.mainClock.advanceTimeBy(16)
        assertDoesNotMoveBack(beforeSecond)
        val afterStart = lineLeft()
        progressGesture(.05f)
        compose.mainClock.advanceTimeBy(16)
        assertDoesNotMoveBack(afterStart)
        val afterProgress = lineLeft()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(16)
        assertDoesNotMoveBack(afterProgress)

        advancePastLineExit(committedAt)
        assertHome(navigation, home)
        // 再等一段时间，排除第二次提交留下延迟 pop 或线路页重新入场。
        compose.mainClock.advanceTimeBy(600)
        assertHome(navigation, home)
    }

    @Test fun gestureStartedWhileLeavingCannotPopTheNextPageWhenItEndsLater() {
        val navigation = openLine(nested = true)
        val previous = compose.runOnIdle { navigation.stack[navigation.stack.lastIndex - 1] }
        val committedAt = commitLineGesture()
        val beforeSecond = lineLeft()
        startGesture()
        progressGesture(.1f)
        compose.mainClock.advanceTimeBy(32)
        assertDoesNotMoveBack(beforeSecond)

        // 第二次手势横跨第一次 pop；恢复空闲后也不能把它当成下一页的返回。
        advancePastLineExit(committedAt)
        compose.runOnIdle {
            assertEquals("已提交的线路页恰好退出一层", 2, navigation.stack.size)
            assertSame(previous, navigation.stack.last())
        }
        compose.onNodeWithText("测试中间站").assertIsDisplayed()
        compose.onNodeWithText("线路").assertDoesNotExist()
        assertEquals(stopRestLeft, textLeft("测试中间站"), .5f)
        progressGesture(.8f)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle {
            assertEquals("重叠手势不能再退出中间页", 2, navigation.stack.size)
            assertSame(previous, navigation.stack.last())
        }
        compose.onNodeWithText("测试中间站").assertIsDisplayed()
        assertEquals(stopRestLeft, textLeft("测试中间站"), .5f)
        assertFalse(compose.activity.isFinishing)

        // 一次新的独立手势仍能正常返回，不能靠永久屏蔽手势通过测试。
        startGesture()
        progressGesture(.7f)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("候车").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, navigation.stack.size) }
        assertFalse(compose.activity.isFinishing)
    }

    @Test fun overlappingGestureCancellationAfterHomeDoesNotRestoreTheLine() {
        val navigation = openLine()
        val home = compose.runOnIdle { navigation.stack.first() }
        val committedAt = commitLineGesture()
        val beforeSecond = lineLeft()
        startGesture()
        progressGesture(.1f)
        compose.mainClock.advanceTimeBy(32)
        assertDoesNotMoveBack(beforeSecond)

        // 栈回首页会禁用预测返回回调，其对第二次手势的取消不能清理已退场页面。
        advancePastLineExit(committedAt)
        assertHome(navigation, home)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.mainClock.advanceTimeBy(400)
        assertHome(navigation, home)
    }

    private fun openLine(nested: Boolean = false): NavigationState {
        compose.waitUntil(10000) { compose.onAllNodesWithText("搜线路 / 站点").fetchSemanticsNodes().isNotEmpty() }
        homeRestLeft = textLeft("候车")
        val navigation = compose.runOnIdle { ViewModelProvider(compose.activity)[NavigationState::class.java] }
        val city = City("xiamen", "厦门市")
        if (nested) {
            compose.runOnUiThread { navigation.push(Screen.Stop(city, Station("测试中间站", "TEST"))) }
            compose.waitUntil(10000) { compose.onAllNodesWithText("测试中间站").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            stopRestLeft = textLeft("测试中间站")
        }
        compose.runOnUiThread {
            navigation.push(Screen.Line(city, LineSummary("竞态测试线路", "1")))
        }
        compose.waitUntil(10000) { compose.onAllNodesWithText("线路").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("线路").assertIsDisplayed()
        lineRestLeft = textLeft("线路")
        compose.mainClock.autoAdvance = false
        return navigation
    }

    private fun event(progress: Float) = BackEventCompat(0f, 350f, progress, BackEventCompat.EDGE_LEFT)

    private fun startGesture() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.dispatchOnBackStarted(event(0f)) }
        compose.mainClock.advanceTimeBy(32)
    }

    private fun progressGesture(progress: Float) {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.dispatchOnBackProgressed(event(progress)) }
        compose.mainClock.advanceTimeBy(32)
    }

    private fun commitLineGesture(): Long {
        startGesture()
        progressGesture(.7f)
        val committedAt = compose.mainClock.currentTime
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        // 只推进 64ms，确保第二次手势落在 380ms 退场动画的中间。
        compose.mainClock.advanceTimeBy(64)
        return committedAt
    }

    private fun advancePastLineExit(committedAt: Long) {
        // 对齐首次提交的截止时间，不能靠第二次手势重新跑完 380ms 来掩盖丢失的 pop。
        compose.mainClock.advanceTimeBy(committedAt + 432 - compose.mainClock.currentTime)
    }

    private fun textLeft(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().left.value

    // 容器的 tag 在自身 graphicsLayer 外，量标题的未裁剪坐标才能观察父图层的真实位移。
    private fun lineLeft() = textLeft("线路") - lineRestLeft

    private fun assertDoesNotMoveBack(previous: Float) {
        val current = lineLeft()
        assertTrue("退场中的线路页不能被第二次手势拉回：$previous -> $current", current + .5f >= previous)
    }

    private fun assertHome(navigation: NavigationState, home: PageEntry) {
        compose.runOnIdle {
            assertEquals("一次退场恰好 pop 一层", 1, navigation.stack.size)
            assertSame(home, navigation.stack.single())
        }
        compose.onNodeWithText("候车").assertIsDisplayed()
        compose.onNodeWithText("线路").assertDoesNotExist()
        assertEquals(homeRestLeft, textLeft("候车"), .5f)
        assertFalse(compose.activity.isFinishing)
    }

    @Test fun systemBackHalfProgressCancelRetainsPageThenCommitPopsOnce() {
        compose.waitUntil(10000) { compose.onAllNodesWithText("搜线路 / 站点").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread {
            androidx.lifecycle.ViewModelProvider(compose.activity)[NavigationState::class.java].push(
                Screen.Stop(com.yll682.houche.core.City("xiamen", "厦门市"), com.yll682.houche.core.Station("测试站", "TEST")))
        }
        compose.waitUntil(10000) { compose.onAllNodesWithText("测试站").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance=false
        val dispatcher=compose.activity.onBackPressedDispatcher
        val before = compose.onNodeWithText("测试站").fetchSemanticsNode().boundsInRoot.left
        fun event(p:Float)=BackEventCompat(0f,350f,p,BackEventCompat.EDGE_LEFT)
        compose.runOnUiThread { dispatcher.dispatchOnBackStarted(event(0f)) }
        compose.mainClock.advanceTimeBy(32)
        compose.runOnUiThread { dispatcher.dispatchOnBackProgressed(event(.5f)) }
        compose.mainClock.advanceTimeBy(32);compose.waitForIdle()
        val middle=compose.onNodeWithText("测试站").fetchSemanticsNode().boundsInRoot.left
        assertTrue("system progress should move the current page: $before -> $middle",middle>before)
        compose.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        compose.mainClock.advanceTimeBy(400);compose.waitForIdle()
        assertEquals(0f,compose.onNodeWithTag("page-container").fetchSemanticsNode().boundsInRoot.left,.5f)
        compose.onNodeWithText("测试站").assertIsDisplayed()
        compose.runOnUiThread { dispatcher.dispatchOnBackStarted(event(0f)) }
        compose.mainClock.advanceTimeBy(32)
        compose.runOnUiThread { dispatcher.dispatchOnBackProgressed(event(.7f)) }
        compose.mainClock.advanceTimeBy(32)
        compose.runOnUiThread { dispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(600);compose.waitForIdle()
        compose.onNodeWithText("候车").assertIsDisplayed()
        assertFalse(compose.activity.isFinishing)
    }
}
