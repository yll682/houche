package com.yll682.houche.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsBusFilled
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import com.yll682.houche.data.MetroTabGlyph
import com.yll682.houche.data.TabBarAccent
import kotlin.math.min

// 厦门地铁官方启动图标（512×512）的两条路径。d 字符串逐字节照抄自
// projects/houche/dist/xiamen-metro-logo.svg，不改坐标、不重画造型。
private const val METRO_M_PATH = """
    M74 372.4 A28.6 28.6 0 0 0 102.6 401 H146.82 V205.3
    L256 303.2 365.18 205.3 V401 H409.4
    A28.6 28.6 0 0 0 438 372.4 V139.6 A28.6 28.6 0 0 0 409.4 111
    H374.95 A26 26 0 0 0 357.62 117.65
    L256 208.81 154.38 117.65
    A26 26 0 0 0 137.05 111 H102.6
    A28.6 28.6 0 0 0 74 139.6 Z"""

private const val METRO_LAMBDA_PATH = """
    M256 209 L364.48 306.03 Q365 306.5 365 307.2
    V400.78 A0.1 0.1 0 0 1 364.83 400.85
    L256 303.18 147.17 400.85
    A0.1 0.1 0 0 1 147 400.78 V307.2
    Q147 306.5 147.52 306.03 Z"""

private val MetroMPath: Path by lazy { PathParser().parsePathString(METRO_M_PATH).toPath() }
private val MetroLambdaPath: Path by lazy { PathParser().parsePathString(METRO_LAMBDA_PATH).toPath() }

// MetroMPath 原始几何边界（74..438 × 111..401），用于统一各状态外框尺寸与居中基准。
internal const val METRO_PATH_WIDTH = 364f
internal const val METRO_PATH_HEIGHT = 290f
internal const val METRO_PATH_CENTER_X = 256f
internal const val METRO_PATH_CENTER_Y = 256f
internal const val METRO_OUTLINE_STROKE_WIDTH = 24f
private const val METRO_TARGET_VB_WIDTH = 440f
private const val METRO_TARGET_VB_HEIGHT = 396f

internal data class MetroTabViewport(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

/**
 * 统一底栏地铁图标在未选中/选中、空心/实心各状态下的实际渲染外框尺寸：
 * - 实心路径（选中态或未选中实心剪影）共用 440×396 视口；
 * - 未选中空心描边会向路径外侧扩展半个描边宽度，等比放大视口以抵消外扩。
 */
internal fun metroTabViewport(selected: Boolean, glyph: MetroTabGlyph): MetroTabViewport {
    val strokeCompensation = if (!selected && glyph == MetroTabGlyph.OUTLINED) {
        (METRO_PATH_WIDTH + METRO_OUTLINE_STROKE_WIDTH) / METRO_PATH_WIDTH
    } else {
        1f
    }
    val vbWidth = METRO_TARGET_VB_WIDTH * strokeCompensation
    val vbHeight = METRO_TARGET_VB_HEIGHT * strokeCompensation
    return MetroTabViewport(
        left = METRO_PATH_CENTER_X - vbWidth / 2f,
        top = METRO_PATH_CENTER_Y - vbHeight / 2f,
        width = vbWidth,
        height = vbHeight
    )
}

// 厦门地铁品牌红（浅色 / 深色微调以保证对比度）。
private val MetroLambdaRedLight = Color(0xFFD70A30)
private val MetroLambdaRedDark = Color(0xFFF0445A)

// 公交挡风玻璃柔和冰蓝点缀。
private val BusGlassLight = Color(0xFFBAE6FD).copy(alpha = 0.9f)
private val BusGlassDark = Color(0xFFD6F0FF).copy(alpha = 0.52f)

// 收藏实心星琥珀金点缀。
private val StarGoldLight = Color(0xFFE59500)
private val StarGoldDark = Color(0xFFFBBF24)

// 设置齿轮中心圆柔和冰蓝点缀。
private val SettingsCoreLight = Color(0xFF7DD3FC)
private val SettingsCoreDark = Color(0xFFBAE6FD)

/**
 * 底栏地铁图标：去掉实心圆角方块，直接用官方 M + Λ 路径绘制。
 * 使用 Offscreen 合成层确保 BlendMode.Clear 只挖开 M 路径，不穿透到底栏背景。
 */
@Composable
internal fun MetroTabIcon(
    selected: Boolean,
    glyph: MetroTabGlyph,
    accent: TabBarAccent,
    color: Color,
    darkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    val lambdaRed = if (darkTheme) MetroLambdaRedDark else MetroLambdaRedLight
    val viewport = metroTabViewport(selected = selected, glyph = glyph)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    ) {
        val scale = min(size.width / viewport.width, size.height / viewport.height)
        val dx = (size.width - viewport.width * scale) / 2f - viewport.left * scale
        val dy = (size.height - viewport.height * scale) / 2f - viewport.top * scale

        withTransform({
            translate(left = dx, top = dy)
            scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
        }) {
            if (!selected) {
                when (glyph) {
                    MetroTabGlyph.OUTLINED -> {
                        val stroke = Stroke(width = METRO_OUTLINE_STROKE_WIDTH, join = StrokeJoin.Round)
                        drawPath(MetroMPath, color = color, style = stroke)
                        drawPath(MetroLambdaPath, color = Color.Black, style = Fill, blendMode = BlendMode.Clear)
                        drawPath(MetroLambdaPath, color = Color.Black, style = stroke, blendMode = BlendMode.Clear)
                        drawPath(MetroLambdaPath, color = color, style = stroke)
                    }
                    MetroTabGlyph.FILLED -> {
                        drawPath(MetroMPath, color = color.copy(alpha = 0.82f), style = Fill)
                        drawPath(MetroLambdaPath, color = Color.Black, style = Fill, blendMode = BlendMode.Clear)
                        drawPath(
                            MetroLambdaPath,
                            color = Color.Black,
                            style = Stroke(width = 16f, join = StrokeJoin.Round),
                            blendMode = BlendMode.Clear
                        )
                        drawPath(MetroLambdaPath, color = color.copy(alpha = 0.42f), style = Fill)
                    }
                }
            } else {
                when (accent) {
                    TabBarAccent.SUBTLE -> {
                        drawPath(MetroMPath, color = color, style = Fill)
                        drawPath(MetroLambdaPath, color = lambdaRed, style = Fill)
                    }
                    TabBarAccent.MONO -> {
                        drawPath(MetroMPath, color = color, style = Fill)
                        drawPath(MetroLambdaPath, color = Color.Black, style = Fill, blendMode = BlendMode.Clear)
                        drawPath(
                            MetroLambdaPath,
                            color = Color.Black,
                            style = Stroke(width = 16f, join = StrokeJoin.Round),
                            blendMode = BlendMode.Clear
                        )
                        drawPath(MetroLambdaPath, color = color.copy(alpha = 0.68f), style = Fill)
                    }
                }
            }
        }
    }
}

/** 公交选中态图标：克制点缀模式下在透明挡风玻璃后垫柔和冰蓝底。 */
@Composable
internal fun BusTabFilledIcon(
    accent: TabBarAccent,
    color: Color,
    darkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize()) {
        if (accent == TabBarAccent.SUBTLE) {
            val glass = if (darkTheme) BusGlassDark else BusGlassLight
            Canvas(Modifier.fillMaxSize()) {
                val sx = size.width / 24f
                val sy = size.height / 24f
                drawRoundRect(
                    color = glass,
                    topLeft = Offset(6f * sx, 6f * sy),
                    size = Size(12f * sx, 5f * sy),
                    cornerRadius = CornerRadius(0.8f * sx, 0.8f * sy)
                )
            }
        }
        Icon(Icons.Filled.DirectionsBusFilled, null, Modifier.fillMaxSize(), tint = color)
    }
}

/** 收藏选中态图标：克制点缀模式下使用琥珀金实心星。 */
@Composable
internal fun FavoritesTabFilledIcon(
    accent: TabBarAccent,
    color: Color,
    darkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    val tint = if (accent == TabBarAccent.SUBTLE) {
        if (darkTheme) StarGoldDark else StarGoldLight
    } else {
        color
    }
    Icon(Icons.Filled.Star, null, modifier.fillMaxSize(), tint = tint)
}

/** 设置选中态图标：克制点缀模式下在齿轮中心孔叠加冰蓝实心圆。 */
@Composable
internal fun SettingsTabFilledIcon(
    accent: TabBarAccent,
    color: Color,
    darkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize()) {
        Icon(Icons.Filled.Settings, null, Modifier.fillMaxSize(), tint = color)
        if (accent == TabBarAccent.SUBTLE) {
            val core = if (darkTheme) SettingsCoreDark else SettingsCoreLight
            Canvas(Modifier.fillMaxSize()) {
                val s = min(size.width, size.height) / 24f
                drawCircle(
                    color = core,
                    radius = 2.9f * s,
                    center = Offset(size.width / 2f, size.height / 2f)
                )
            }
        }
    }
}
