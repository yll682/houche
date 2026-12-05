package com.yll682.houche.screenshot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.BackEventCompat
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.yll682.houche.BackGestureTransformKey
import com.yll682.houche.MainActivity
import com.yll682.houche.NavigationState
import com.yll682.houche.Screen
import com.yll682.houche.core.City
import com.yll682.houche.core.LineSummary
import com.yll682.houche.core.Station
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-notnight-xxhdpi")
class PredictiveBackShotTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val outputDirectory = System.getProperty("screenshots.dir")?.takeIf { it.isNotBlank() }
    private val gridColors = intArrayOf(0xff20b7c9.toInt(), 0xfff1c75b.toInt(), 0xffe88586.toInt(), 0xff758bd3.toInt())

    // Gradle 保留既有截图目录默认值；验收图只在命令行显式指定目录时生成，连 Activity 也不额外启动。
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            assumeTrue("需显式传入 -Dscreenshots.dir", java.lang.Boolean.getBoolean("screenshots.explicit") && outputDirectory != null)
        }
    }).around(compose)

    @Test fun halfProgressFromLeftEdge() = captureDrag(BackEventCompat.EDGE_LEFT, "back-drag-left.png")

    @Test fun halfProgressFromRightEdge() = captureDrag(BackEventCompat.EDGE_RIGHT, "back-drag-right.png")

    private fun captureDrag(edge: Int, filename: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText("搜线路 / 站点").fetchSemanticsNodes().isNotEmpty() }
        val view = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val navigation = compose.runOnIdle { ViewModelProvider(compose.activity)[NavigationState::class.java] }
        val title = "实验幼儿园"
        compose.runOnUiThread {
            // 只合成底图 fixture；前景和手势变换均由真实 HoucheRoot 绘制。
            navigation.stack.last().preview = gridPreview(view.width, view.height)
            navigation.push(Screen.Stop(City("xiamen", "厦门市"), Station(title, "TEST-SHOT", distance = 365.0,
                lines = listOf(
                    LineSummary("3路", "2", "第一码头", "莲花五村"),
                    LineSummary("45路", "2", "厦大（南普陀）", "金尚公交场站"),
                    LineSummary("130路", "1", "火车站南广场", "长浩东路")
                ))))
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        val direction = if (edge == BackEventCompat.EDGE_LEFT) 1f else -1f
        val density = compose.activity.resources.displayMetrics.density
        val startX = if (direction > 0f) 0f else view.width.toFloat()
        val startY = view.height * .4f
        compose.runOnUiThread {
            compose.activity.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(startX, startY, 0f, edge))
        }
        compose.mainClock.advanceTimeBy(32)
        compose.runOnUiThread {
            compose.activity.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(startX + direction * 60f * density, startY + 40f * density, .5f, edge))
        }
        compose.mainClock.advanceTimeBy(32)
        compose.waitForIdle()

        val transform = compose.onNodeWithTag("page-container").fetchSemanticsNode().config[BackGestureTransformKey]
        assertEquals(.9175f, transform.scale, .00001f)
        assertEquals(direction * 60f * density, transform.translationX, .01f)
        assertEquals(8f * density, transform.translationY, .01f)
        assertEquals(1.025f, transform.backgroundScale, .00001f)
        compose.onNodeWithTag("back-scrim").assertExists()
        compose.onNodeWithTag("back-preview").assertExists()

        // 沿用 ScreenshotTest 的 NATIVE Canvas 路径，避开 Robolectric 的 PixelCopy 等待问题。
        lateinit var bitmap: Bitmap
        compose.runOnUiThread {
            bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
        }
        assertEquals(1233, bitmap.width)
        assertEquals(2673, bitmap.height)
        assertGridCoversExposedEdges(bitmap, edge, transform.backgroundScale, transform.scrimAlpha)
        val directory = File(requireNotNull(outputDirectory))
        assertTrue("截图目录应可用", directory.isDirectory || directory.mkdirs())
        val file = File(directory, filename)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        assertTrue("应写出完整 PNG", file.length() > 0)

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("截图不能提交返回", 2, navigation.stack.size) }
    }

    private fun assertGridCoversExposedEdges(bitmap: Bitmap, edge: Int, scale: Float, scrimAlpha: Float) {
        val width = bitmap.width
        val height = bitmap.height
        val exposedX = if (edge == BackEventCompat.EDGE_LEFT) 4 else width - 5
        // 容器自身的布局坐标可能不含 graphicsLayer，直接检查渲染像素，防止露边时假通过。
        val samples = listOf(4 to 4, (width - 5) to 4, 4 to (height - 5), (width - 5) to (height - 5),
            (width * .4f).toInt() to 4, (width * .4f).toInt() to (height - 5), exposedX to (height * .4f).toInt())
        for ((x, y) in samples) {
            val sourceX = (x - width / 2f) / scale + width / 2f
            val sourceY = (y - height / 2f) / scale + height / 2f
            val column = (sourceX / (width / 6f)).toInt()
            val row = (sourceY / (height / 12f)).toInt()
            val expected = gridColors[(row + column) % gridColors.size]
            val actual = bitmap.getPixel(x, y)
            for (shift in listOf(16, 8, 0)) {
                val expectedChannel = ((expected shr shift) and 255) * (1f - scrimAlpha)
                val actualChannel = ((actual shr shift) and 255).toFloat()
                assertEquals("($x,$y) 必须绘制底图网格而非主题底色", expectedChannel, actualChannel, 2f)
            }
        }
    }

    private fun gridPreview(width: Int, height: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cellWidth = width / 6f
        val cellHeight = height / 12f
        for (row in 0 until 12) for (column in 0 until 6) {
            paint.color = gridColors[(row + column) % gridColors.size]
            canvas.drawRect(column * cellWidth, row * cellHeight, (column + 1) * cellWidth, (row + 1) * cellHeight, paint)
            paint.color = Color.WHITE
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 6f
            canvas.drawRect(column * cellWidth, row * cellHeight, (column + 1) * cellWidth, (row + 1) * cellHeight, paint)
            paint.style = Paint.Style.FILL
            paint.color = 0xff17384c.toInt()
            paint.textSize = 32f
            canvas.drawText("${row + 1}:${column + 1}", column * cellWidth + 16f, row * cellHeight + 48f, paint)
        }
        return bitmap.asImageBitmap()
    }
}
