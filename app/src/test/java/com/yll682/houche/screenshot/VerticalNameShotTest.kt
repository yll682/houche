package com.yll682.houche.screenshot

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.ui.components.VerticalText
import com.yll682.houche.ui.theme.HoucheShapes
import com.yll682.houche.ui.theme.HoucheTypography
import com.yll682.houche.ui.theme.LightColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * 竖排站名遇到括号的**出图 + 硬断言**。
 *
 * 用户反馈：「候车App中竖排文字在遇到符号时（例如括号）显示有误，请修正」。
 * 半角括号在竖排里是一根细瘦的小弧线，像渲染坏了；按纵书规范（维基百科《纵书与横书》：
 * 「引號、括號、書名號、破折號等會旋轉90度書寫」）应该转 90° 变成横躺的宽弧 `︵` / `︶`。
 *
 * 这张图写给主控看：`docs/screenshots/vertical-name-punctuation.png`
 * 从左到右：① 没有符号的站名（快路径，与改动前逐像素一致）② 带括号的站名（慢路径）
 * ③ 同样内容放大一倍（字号与行距都乘二，方便肉眼判断括号是宽扁的横弧，不是细瘦的竖弧）。
 *
 * 断言不靠肉眼：
 * 1. 带括号的列比不带的多 2 格高（括号占 2 格）；
 * 2. 慢路径的行距与快路径**一模一样**（一行就是一行，不许挤不许松）；
 * 3. 括号格的墨迹**横向比汉字宽、竖向比汉字矮**（转 90° 后的宽扁弧线就是这么个形状）；
 * 4. 括号弧线横向居中、纵向在自己那格的中线上，且**不超出量出来的列宽**（地铁位置条不许撞邻列）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi", application = android.app.Application::class)
class VerticalNameShotTest {

    @get:Rule val compose = createComposeRule()

    /** 与公交站点图竖排站名**完全同一份样式**（labelMedium 12sp，行高 18sp）。 */
    private val style = HoucheTypography.labelMedium.copy(lineHeight = 18.sp)

    /** 放大版：字号与行距都乘二（真正的线性放大，肉眼好判断弧线形状）。 */
    private val zoomStyle = HoucheTypography.labelMedium.copy(fontSize = 24.sp, lineHeight = 36.sp)

    private val plainName = "南门兜站地铁站"
    private val bracketedName = "南门兜站(地铁站)"

    /** 句读那一档：第 5 格是逗号，纵书时它该落在格子的右上角。 */
    private val cornerName = "南门兜站，地铁站"

    @Composable
    private fun Scene() {
        MaterialTheme(colorScheme = LightColors, typography = HoucheTypography, shapes = HoucheShapes) {
            Surface(Modifier.fillMaxSize(), color = Color.White) {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.Top) {
                    VerticalText(
                        plainName,
                        Modifier.testTag("plain"),
                        style = style,
                        color = Color.Black,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.width(32.dp))
                    VerticalText(
                        bracketedName,
                        Modifier.testTag("bracketed"),
                        style = style,
                        color = Color.Black,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.width(32.dp))
                    VerticalText(
                        plainName,
                        Modifier.testTag("zoomPlain"),
                        style = zoomStyle,
                        color = Color.Black,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.width(32.dp))
                    VerticalText(
                        bracketedName,
                        Modifier.testTag("zoom"),
                        style = zoomStyle,
                        color = Color.Black,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.width(32.dp))
                    // 句读（，。、）挪到格子右上角那一档，顺带出图看一眼。
                    VerticalText(
                        cornerName,
                        Modifier.testTag("corner"),
                        style = style,
                        color = Color.Black,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    @Test
    fun bracketedVerticalNameIsAFlatWideArc() {
        compose.setContent { Scene() }
        compose.waitForIdle()

        val plain = compose.onNodeWithTag("plain").fetchSemanticsNode().boundsInRoot
        val bracketed = compose.onNodeWithTag("bracketed").fetchSemanticsNode().boundsInRoot
        val zoomPlain = compose.onNodeWithTag("zoomPlain").fetchSemanticsNode().boundsInRoot
        val zoom = compose.onNodeWithTag("zoom").fetchSemanticsNode().boundsInRoot
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val metrics = context.resources.displayMetrics
        val fontScale = context.resources.configuration.fontScale
        val cellHeight = 18f * metrics.density * fontScale
        val em = 12f * metrics.density * fontScale

        // ① 带括号的列比不带的多 2 格高（括号占 2 格）。
        assertEquals(
            "带括号的列必须比不带的多 2 格高（实际 ${bracketed.height - plain.height}px，一格 ${cellHeight}px）",
            2 * cellHeight, bracketed.height - plain.height, 1f
        )

        val bitmap = drawRoot()

        // ② 慢路径的行距必须与快路径一模一样（一行就是一行）。
        val slowBands = inkBands(bitmap, bracketed)
        val fastBands = inkBands(bitmap, plain)
        val slowPitch = (slowBands[1].first - slowBands[0].first).toFloat()
        val fastPitch = (fastBands[1].first - fastBands[0].first).toFloat()
        assertEquals("慢路径的行距必须与快路径一样", fastPitch, slowPitch, 1f)

        // ③ 括号格的墨迹：横向比汉字宽、竖向比汉字矮（宽扁的横弧，不是细瘦的竖弧）。
        val hanInk = inkBox(bitmap, bracketed, 3, cellHeight)
        val openInk = inkBox(bitmap, bracketed, 4, cellHeight)
        val closeInk = inkBox(bitmap, bracketed, 8, cellHeight)
        assertTrue("第 5 格应该是开括号", openInk.width > 0)
        assertTrue(
            "开括号的墨迹必须比汉字宽（横躺的宽弧）：括号 ${openInk.width}px vs 汉字 ${hanInk.width}px",
            openInk.width > hanInk.width
        )
        assertTrue(
            "开括号的墨迹必须比汉字矮（宽扁的横弧）：括号 ${openInk.height}px vs 汉字 ${hanInk.height}px",
            openInk.height < hanInk.height
        )
        assertTrue(
            "闭括号的墨迹必须比汉字宽：括号 ${closeInk.width}px vs 汉字 ${hanInk.width}px",
            closeInk.width > hanInk.width
        )
        assertTrue(
            "闭括号的墨迹必须比汉字矮：括号 ${closeInk.height}px vs 汉字 ${hanInk.height}px",
            closeInk.height < hanInk.height
        )

        // ④ 横向居中：括号弧线的中线与列中线基本重合（不左靠也不右靠）。
        val columnCenter = (bracketed.left + bracketed.right) / 2f
        assertTrue(
            "开括号必须横向居中：弧线中线 ${openInk.centerX()} vs 列中线 $columnCenter",
            abs(openInk.centerX() - columnCenter) <= 0.15f * em
        )
        assertTrue(
            "闭括号必须横向居中：弧线中线 ${closeInk.centerX()} vs 列中线 $columnCenter",
            abs(closeInk.centerX() - columnCenter) <= 0.15f * em
        )

        // ⑤ 竖向居中：弧线中线落在自己那格的中线上（不上飘也不下沉）。
        val openCellCenter = bracketed.top + 4.5f * cellHeight
        val closeCellCenter = bracketed.top + 8.5f * cellHeight
        assertTrue(
            "开括号必须在格子里居中：弧线中线 ${openInk.centerY()} vs 格中线 $openCellCenter",
            abs(openInk.centerY() - openCellCenter) <= 0.15f * em
        )
        assertTrue(
            "闭括号必须在格子里居中：弧线中线 ${closeInk.centerY()} vs 格中线 $closeCellCenter",
            abs(closeInk.centerY() - closeCellCenter) <= 0.15f * em
        )

        // ⑥ 墨迹不许超出量出来的列宽（地铁位置条里撞到邻列就会糊成一片）。
        assertTrue(
            "括号墨迹不许超出列宽：${openInk.left}..${openInk.right} vs 列 ${bracketed.left}..${bracketed.right}",
            openInk.left >= bracketed.left - 1f && openInk.right <= bracketed.right + 1f
        )

        // ⑦ 句读（，。、）：不旋转，挪到格子的右上角（纵书规范）。
        val corner = compose.onNodeWithTag("corner").fetchSemanticsNode().boundsInRoot
        val cornerInk = inkBox(bitmap, corner, 4, cellHeight)
        assertTrue("第 5 格应该是逗号", cornerInk.width > 0)
        val cornerCellCenterX = (corner.left + corner.right) / 2f
        val cornerCellCenterY = corner.top + 4.5f * cellHeight
        assertTrue(
            "句读必须落在格子的右上角：墨迹中线 ${cornerInk.centerX()},${cornerInk.centerY()} vs 格心 $cornerCellCenterX,$cornerCellCenterY",
            cornerInk.centerX() > cornerCellCenterX && cornerInk.centerY() < cornerCellCenterY
        )

        // 出图：裁到内容那一块，主控直接看括号是不是横躺的宽弧。
        val left = minOf(plain.left, bracketed.left, zoomPlain.left, zoom.left, corner.left)
        val top = minOf(plain.top, bracketed.top, zoomPlain.top, zoom.top, corner.top)
        val right = maxOf(plain.right, bracketed.right, zoomPlain.right, zoom.right, corner.right)
        val bottom = maxOf(plain.bottom, bracketed.bottom, zoomPlain.bottom, zoom.bottom, corner.bottom)
        val file = File(requireNotNull(System.getProperty("screenshots.dir")), "vertical-name-punctuation.png")
            .apply { parentFile?.mkdirs() }
        val crop = Bitmap.createBitmap(
            bitmap,
            (left - 8).toInt(),
            (top - 8).toInt(),
            (right - left + 16).toInt(),
            (bottom - top + 16).toInt()
        )
        crop.compress(Bitmap.CompressFormat.PNG, 100, file.outputStream())
        assertTrue("截图应已写出：${file.absolutePath}", file.length() > 0)
    }

    /** 整帧取像素：直接 draw 根视图（与位置条那几支像素断言同一个办法）。 */
    private fun drawRoot(): Bitmap {
        val view = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        lateinit var bitmap: Bitmap
        compose.runOnUiThread {
            bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
        }
        return bitmap
    }

    /** 一列里每一段墨迹的行区间（从上到下）。 */
    private fun inkBands(bitmap: Bitmap, column: Rect): List<IntRange> {
        val rows = (column.top.toInt()..column.bottom.toInt()).filter { y ->
            (column.left.toInt() until column.right.toInt()).any { x -> isInk(bitmap, x, y) }
        }
        if (rows.isEmpty()) return emptyList()
        val bands = mutableListOf<IntRange>()
        var start = rows.first()
        var last = rows.first()
        for (y in rows.drop(1)) {
            if (y - last > 2) {
                bands += start..last
                start = y
            }
            last = y
        }
        bands += start..last
        return bands
    }

    /** 一个格子里墨迹的外接框（白底黑字：亮度低于一半算墨）。 */
    private fun inkBox(bitmap: Bitmap, column: Rect, cell: Int, cellHeight: Float): Box {
        val top = (column.top + cell * cellHeight).toInt()
        val bottom = (column.top + (cell + 1) * cellHeight).toInt().coerceAtMost(bitmap.height)
        val left = column.left.toInt().coerceAtLeast(0)
        val right = column.right.toInt().coerceAtMost(bitmap.width)
        var minX = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var minY = Int.MAX_VALUE
        var maxY = Int.MIN_VALUE
        for (y in top until bottom) {
            for (x in left until right) {
                if (isInk(bitmap, x, y)) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (minX > maxX) return Box(0f, 0f, 0f, 0f)
        return Box(minX.toFloat(), minY.toFloat(), (maxX - minX + 1).toFloat(), (maxY - minY + 1).toFloat())
    }

    /** 白底黑字：亮度低于一半算墨。 */
    private fun isInk(bitmap: Bitmap, x: Int, y: Int): Boolean {
        if (x < 0 || y < 0 || x >= bitmap.width || y >= bitmap.height) return false
        val pixel = bitmap.getPixel(x, y)
        val luminance = (((pixel shr 16) and 255) * .2126 + ((pixel shr 8) and 255) * .7152 + (pixel and 255) * .0722)
        return luminance < 128
    }

    /** 墨迹外接框。 */
    private data class Box(val left: Float, val top: Float, val width: Float, val height: Float) {
        val right: Float get() = left + width
        val bottom: Float get() = top + height
        fun centerX(): Float = left + width / 2f
        fun centerY(): Float = top + height / 2f
    }
}