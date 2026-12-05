package com.yll682.houche

import androidx.activity.BackEventCompat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.ViewModelProvider
import com.yll682.houche.core.City
import com.yll682.houche.core.Station
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class PredictiveBackTransformTest {
    private fun transform(
        progress: Float,
        edge: Int = BackEventCompat.EDGE_LEFT,
        deltaX: Float? = null,
        deltaY: Float = 0f,
        width: Float = 400f,
        density: Float = 1f,
        radius: Float = 32f * density
    ) = predictiveBackTransform(progress, edge, deltaX, deltaY, width, density, radius)

    @Test fun zeroProgressHasNoPageTransformEvenWhenTouchCoordinatesChanged() {
        val zero = transform(0f, deltaX = 200f, deltaY = -400f)
        assertEquals(1f, zero.scale, 0f)
        assertEquals(0f, zero.translationX, 0f)
        assertEquals(0f, zero.translationY, 0f)
        assertEquals(0f, zero.cornerRadius, 0f)
        assertEquals(1f, zero.alpha, 0f)
        assertEquals(0f, zero.scrimAlpha, 0f)
        assertEquals(1f, zero.backgroundScale, 0f)
    }

    @Test fun scaleAndCornersUseDeceleratedProgressAndFixedTargets() {
        val half = transform(.5f)
        val end = transform(1f, radius = 36f)
        assertTrue(end.scale in .88f.. .90f)
        assertEquals(.89f, end.scale, .00001f)
        assertTrue("前半程应已完成大部分缩放", half.scale < (1f + end.scale) / 2f)
        assertEquals(36f, end.cornerRadius, .00001f)
        assertEquals(24f, half.cornerRadius, .00001f)
    }

    @Test fun physicalHorizontalDragUsesEdgeDirectionAndExplicitLimits() {
        assertEquals(40f, transform(.5f, deltaX = 40f).translationX, .00001f)
        assertEquals(0f, transform(.5f, deltaX = 0f).translationX, 0f)
        assertEquals(-40f, transform(.5f, BackEventCompat.EDGE_RIGHT, -40f).translationX, .00001f)
        // 相同进度的两次采样，水平位移仍须跟着真实触点变化。
        assertEquals(70f, transform(.5f, deltaX = 70f).translationX, .00001f)
        assertEquals(96f, transform(.5f, deltaX = 1000f).translationX, .00001f)
        assertEquals(-96f, transform(.5f, BackEventCompat.EDGE_RIGHT, -1000f).translationX, .00001f)
        assertEquals(50f, transform(.5f, deltaX = 1000f, width = 200f).translationX, .00001f)
    }

    @Test fun unavailableHorizontalTouchFallsBackToProgressOnBothEdges() {
        val left = transform(.5f)
        val right = transform(.5f, BackEventCompat.EDGE_RIGHT)
        assertEquals(72f, left.translationX, .00001f)
        assertEquals(-72f, right.translationX, .00001f)
        assertEquals(left, transform(.5f, deltaX = Float.NaN))
        assertTrue(transform(.8f).translationX > left.translationX)
    }

    @Test fun verticalDragUsesRelativeDistanceWithDampingAndDensityAwareClamp() {
        assertEquals(24f, transform(.5f, deltaY = 120f).translationY, .00001f)
        assertEquals(-24f, transform(.5f, deltaY = -120f).translationY, .00001f)
        assertEquals(64f, transform(.5f, deltaY = 10000f).translationY, .00001f)
        assertEquals(-64f, transform(.5f, deltaY = -10000f).translationY, .00001f)
        assertEquals(128f, transform(.5f, deltaY = 10000f, density = 2f).translationY, .00001f)
    }

    @Test fun exposedPreviewSettlesToOriginalSizeWhileItsScrimMonotonicallyFades() {
        val samples = listOf(.001f, .1f, .25f, .5f, .75f, 1f).map { transform(it) }
        assertTrue(samples.first().backgroundScale in 1.099f.. 1.10f)
        samples.zipWithNext { before, after ->
            assertTrue(after.backgroundScale <= before.backgroundScale)
            assertTrue(after.scrimAlpha <= before.scrimAlpha)
        }
        assertEquals(1f, samples.last().backgroundScale, .00001f)
        assertEquals(0f, samples.last().scrimAlpha, .00001f)
        assertEquals(.24f * .25f, transform(.5f).scrimAlpha, .00001f)
    }

    @Test fun previewCoversScreenThroughoutDragCommitAndCancellationAndEndsAtOriginalSize() {
        for (step in 0..100) {
            val drag = transform(step / 100f)
            assertTrue("拖动底图不得小于全屏", drag.backgroundScale >= 1f)
            for (frame in 0..100) {
                val fraction = frame / 100f
                val commit = completeBackGestureTransform(drag, fraction, BackEventCompat.EDGE_LEFT, 400f)
                val cancel = interpolateBackGestureTransform(drag, BackGestureTransform(), fraction)
                assertTrue("提交底图不得露边", commit.backgroundScale >= 1f)
                assertTrue("取消底图不得露边", cancel.backgroundScale >= 1f)
            }
            assertEquals("提交首帧必须保留拖动尺度", drag.backgroundScale,
                completeBackGestureTransform(drag, 0f, BackEventCompat.EDGE_LEFT, 400f).backgroundScale, 0f)
            assertEquals("pop 前底图必须回到真实页面的原尺寸", 1f,
                completeBackGestureTransform(drag, 1f, BackEventCompat.EDGE_LEFT, 400f).backgroundScale, 0f)
        }
        assertEquals("p=1 已与真实页面同尺度", 1f, transform(1f).backgroundScale, 0f)
    }

    @Test fun commitStartsAtCurrentDragAndEndsOffscreenSmallerAndTransparent() {
        for (edge in listOf(BackEventCompat.EDGE_LEFT, BackEventCompat.EDGE_RIGHT)) {
            val direction = if (edge == BackEventCompat.EDGE_LEFT) 1f else -1f
            val start = transform(.37f, edge, direction * 45f, 80f)
            assertEquals(start, completeBackGestureTransform(start, 0f, edge, 400f))
            val middle = completeBackGestureTransform(start, .5f, edge, 400f)
            val end = completeBackGestureTransform(start, 1f, edge, 400f)
            assertTrue(middle.scale < start.scale)
            assertTrue(direction * middle.translationX > direction * start.translationX)
            assertTrue(middle.alpha < start.alpha && middle.alpha > 0f)
            assertEquals(.84f, end.scale, .00001f)
            assertEquals(direction * 496f, end.translationX, .00001f)
            assertEquals(0f, end.translationY, 0f)
            assertEquals(start.cornerRadius, end.cornerRadius, .00001f)
            assertEquals(0f, end.alpha, 0f)
            assertEquals(1f, end.backgroundScale, 0f)
            assertEquals(0f, end.scrimAlpha, 0f)
        }
    }

    @Test fun cancellationInterpolationStartsContinuouslyAndEndsAtExactIdentity() {
        val start = transform(.63f, deltaX = 50f, deltaY = -120f)
        val end = BackGestureTransform()
        assertEquals(start, interpolateBackGestureTransform(start, end, 0f))
        val middle = interpolateBackGestureTransform(start, end, .5f)
        assertTrue(middle.scale > start.scale && middle.scale < 1f)
        assertEquals(start.translationX / 2f, middle.translationX, .00001f)
        assertEquals(start.translationY / 2f, middle.translationY, .00001f)
        assertTrue(middle.cornerRadius < start.cornerRadius)
        assertTrue(middle.scrimAlpha < start.scrimAlpha)
        assertEquals(end, interpolateBackGestureTransform(start, end, 1f))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class PredictiveBackGestureTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val title = "手势测试站"
    private val city = City("xiamen", "厦门市")

    @Test fun halfProgressFromEitherEdgeScalesRealContentTracksInitialTouchAndCancelsToIdentity() {
        val navigation = openStop()
        val baseline = titleBounds()
        val page = compose.onRoot().getUnclippedBoundsInRoot()
        val density = compose.activity.resources.displayMetrics.density
        for (edge in listOf(BackEventCompat.EDGE_LEFT, BackEventCompat.EDGE_RIGHT)) {
            val startX = if (edge == BackEventCompat.EDGE_LEFT) 10f else 1220f
            val deltaX = if (edge == BackEventCompat.EDGE_LEFT) 180f else -180f
            start(edge, startX, 350f)
            progress(.5f, edge, startX + deltaX, 470f)

            val middle = transform()
            val bounds = titleBounds()
            assertTrue("半程应缩放整页而非仅平移", middle.scale < .95f)
            assertEquals(middle.scale, bounds.width.value / baseline.width.value, .003f)
            assertEquals(middle.scale, bounds.height.value / baseline.height.value, .003f)
            assertEquals("首个 progress 必须相对真正的 start 计算 X", deltaX, middle.translationX, .01f)
            assertEquals("Y 必须减去真正的手势起点后再乘 0.2", 24f, middle.translationY, .01f)
            assertTrue(middle.cornerRadius > 0f)
            assertTrue(middle.scrimAlpha > 0f)
            assertEquals(1.025f, middle.backgroundScale, .00001f)
            assertEquals(baseline.left.value * middle.scale + page.width.value * (1f - middle.scale) / 2f + deltaX / density,
                bounds.left.value, .1f)
            assertEquals(baseline.top.value * middle.scale + page.height.value * (1f - middle.scale) / 2f + 24f / density,
                bounds.top.value, .1f)
            compose.onNodeWithTag("back-preview").assertExists()
            compose.onNodeWithTag("back-scrim").assertExists()

            cancel()
            assertIdentity()
            compose.onNodeWithTag("back-preview").assertDoesNotExist()
            compose.onNodeWithTag("back-scrim").assertDoesNotExist()
            assertEquals(baseline, titleBounds())
            compose.runOnIdle { assertEquals("取消不能改变导航栈", 2, navigation.stack.size) }
        }
    }

    @Test fun rightEdgeCommitContinuesFromDragThenPopsExactlyOneLayerAndClearsNextPage() {
        val navigation = openStop(nested = true)
        val previous = compose.runOnIdle { navigation.stack[navigation.stack.lastIndex - 1] }
        start(BackEventCompat.EDGE_RIGHT, 1220f, 350f)
        progress(.5f, BackEventCompat.EDGE_RIGHT, 1040f, 470f)
        val drag = transform()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(32)
        val leaving = transform()
        assertTrue("提交只能继续缩小", leaving.scale <= drag.scale)
        assertTrue("右侧提交应继续向左退场", leaving.translationX <= drag.translationX)
        assertTrue(leaving.alpha < 1f)
        compose.runOnIdle { assertEquals("380ms 退场结束前不可提前 pop", 3, navigation.stack.size) }

        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle {
            assertEquals(2, navigation.stack.size)
            assertSame(previous, navigation.stack.last())
        }
        assertIdentity()
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.onNodeWithText("中间测试站").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle { assertEquals("提交只退一层", 2, navigation.stack.size) }
        assertFalse(compose.activity.isFinishing)
    }

    @Test fun aNewDragDuringCancellationCannotBeResetByOldGestureCleanup() {
        val navigation = openStop()
        start(BackEventCompat.EDGE_LEFT, 10f, 350f)
        progress(.7f, BackEventCompat.EDGE_LEFT, 190f, 450f)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.mainClock.advanceTimeBy(64)
        assertTrue("回弹尚未结束", transform().scale < 1f)

        start(BackEventCompat.EDGE_RIGHT, 1220f, 500f)
        progress(.5f, BackEventCompat.EDGE_RIGHT, 1040f, 380f)
        val current = transform()
        assertEquals(-180f, current.translationX, .01f)
        assertEquals(-24f, current.translationY, .01f)
        compose.mainClock.advanceTimeBy(400)
        assertEquals("旧手势 finally 不能清零新手势", current, transform())
        cancel()
        assertIdentity()
        compose.runOnIdle { assertEquals(2, navigation.stack.size) }
    }

    @Test fun startWithoutProgressCanCancelAndButtonBackStillPopsOnce() {
        val navigation = openStop()
        start(BackEventCompat.EDGE_RIGHT, 1220f, 600f)
        cancel()
        assertIdentity()
        compose.runOnIdle { assertEquals(2, navigation.stack.size) }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle { assertEquals(1, navigation.stack.size) }
        assertIdentity()
        compose.onNodeWithText("候车").assertIsDisplayed()
        assertFalse(compose.activity.isFinishing)
    }

    @Test fun unavailableStartCoordinatesUseProgressFallbackWithoutInventingAnOrigin() {
        val navigation = openStop()
        val density = compose.activity.resources.displayMetrics.density
        val width = compose.onNodeWithTag("page-container").getUnclippedBoundsInRoot().width.value * density
        start(BackEventCompat.EDGE_LEFT, Float.NaN, Float.NaN)
        progress(.5f, BackEventCompat.EDGE_LEFT, 200f, 470f)
        val middle = transform()
        assertEquals(minOf(width * .25f, 96f * density) * .75f, middle.translationX, .01f)
        assertEquals("没有有效起始 Y 时不得把后续坐标伪装成位移", 0f, middle.translationY, 0f)
        assertTrue(middle.scale < 1f)
        cancel()
        assertIdentity()
        compose.runOnIdle { assertEquals(2, navigation.stack.size) }
    }

    private fun openStop(nested: Boolean = false): NavigationState {
        compose.waitUntil(10000) { compose.onAllNodesWithText("搜线路 / 站点").fetchSemanticsNodes().isNotEmpty() }
        val navigation = compose.runOnIdle { ViewModelProvider(compose.activity)[NavigationState::class.java] }
        if (nested) {
            compose.runOnUiThread { navigation.push(Screen.Stop(city, Station("中间测试站", "TEST-MIDDLE"))) }
            compose.waitUntil(10000) { compose.onAllNodesWithText("中间测试站").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
        }
        compose.runOnUiThread {
            // 内存快照只用于确认背景层随手势出现；不写截图文件。
            navigation.stack.last().preview = ImageBitmap(8, 8)
            navigation.push(Screen.Stop(city, Station(title, "TEST")))
        }
        compose.waitUntil(10000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        return navigation
    }

    private fun start(edge: Int, x: Float, y: Float) {
        compose.runOnUiThread {
            compose.activity.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(x, y, 0f, edge))
        }
        compose.mainClock.advanceTimeBy(32)
    }

    private fun progress(value: Float, edge: Int, x: Float, y: Float) {
        compose.runOnUiThread {
            compose.activity.onBackPressedDispatcher.dispatchOnBackProgressed(BackEventCompat(x, y, value, edge))
        }
        compose.mainClock.advanceTimeBy(32)
    }

    private fun cancel() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
    }

    private fun titleBounds(): DpRect {
        val node = compose.onNodeWithText(title).fetchSemanticsNode()
        return compose.runOnIdle {
            val coordinates = node.layoutInfo.coordinates
            // 内置未裁剪 bounds 只把布局尺寸加到起点，缩放须把两个端点都映射到根坐标。
            val topLeft = coordinates.localToRoot(Offset.Zero)
            val bottomRight = coordinates.localToRoot(Offset(coordinates.size.width.toFloat(), coordinates.size.height.toFloat()))
            with(node.layoutInfo.density) {
                DpRect(topLeft.x.toDp(), topLeft.y.toDp(), bottomRight.x.toDp(), bottomRight.y.toDp())
            }
        }
    }

    private fun transform() = compose.onNodeWithTag("page-container").fetchSemanticsNode().config[BackGestureTransformKey]

    private fun assertIdentity() {
        assertEquals("回弹或换页后必须清除所有旧变换", BackGestureTransform(), transform())
    }
}
