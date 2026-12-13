package com.yll682.houche.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

// 厦门地铁官方启动图标（512×512）的两条路径。d 字符串逐字节照抄自
// projects/houche/dist/xiamen-metro-logo.svg，不改坐标、不重画造型；
// 整体大小由 ImageVector 的 viewport（512 → 20.dp）等比缩放完成，绝不各向拉伸。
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

// 圆角方块底：铺满 512×512，圆角半径 115.2（徽标边长的 22.5%，即 20.dp 徽标上的 4.5.dp）。
private const val METRO_TILE_PATH =
    "M115.2 0 H396.8 A115.2 115.2 0 0 1 512 115.2 V396.8 A115.2 115.2 0 0 1 396.8 512 " +
        "H115.2 A115.2 115.2 0 0 1 0 396.8 V115.2 A115.2 115.2 0 0 1 115.2 0 Z"

// 品牌色：白 M + 红 Λ 是厦门地铁标志的辨识点，必须留住；
// 方块底改用 App 主题蓝 #298ACF（浅色主题 primary，和选中态的公交图标同一蓝），
// 原来的品牌深蓝 #002978 在浅色底栏里是一块黑砖，和旁边三个细线图标完全不是一路。
// 深色主题同样用 #298ACF：深色底上这个蓝更跳，也和其余 Tab 的亮蓝同一系。
private val MetroBrandBlue = Color(0xFF298ACF)
private val MetroBrandRed = Color(0xFFD70A30)

// 未选中态：底色取与另外三个 Tab 图标同一灰度（浅色主题 onSurfaceVariant = #808384，
// 深色主题 #7D8B99），M 保持白色。
// Λ 用 App 主题的 secondary（#5A6472）而不是纯白：纯白会和白色 M 的 V 谷糊成一个
// 「领结」，认不出是厦门地铁标志；压成 secondary 之后 M 与 Λ 都认得出，
// 选中时红色 Λ 像亮起来，两态剪影一致、过渡自然。
private val MetroMonoTile = Color(0xFF808384)
private val MetroMonoLambda = Color(0xFF5A6472)

// 徽标整体 20.dp：放在 24.dp 槽位正中，两边各留 2.dp 呼吸。
private const val METRO_BADGE_SIZE = 20

// 两枚徽标剪影完全一致（同 tile + 同 M + 同 Λ），只差底色与 Λ 的颜色。
private fun buildMetroBadge(tile: Color, lambda: Color): ImageVector =
    ImageVector.Builder(
        name = "MetroBadge",
        defaultWidth = METRO_BADGE_SIZE.dp,
        defaultHeight = METRO_BADGE_SIZE.dp,
        viewportWidth = 512f,
        viewportHeight = 512f
    )
        .addPath(
            pathData = PathParser().parsePathString(METRO_TILE_PATH).toNodes(),
            fill = SolidColor(tile)
        )
        .addPath(
            pathData = PathParser().parsePathString(METRO_M_PATH).toNodes(),
            fill = SolidColor(Color.White)
        )
        .addPath(
            pathData = PathParser().parsePathString(METRO_LAMBDA_PATH).toNodes(),
            fill = SolidColor(lambda)
        )
        .build()

/** 未选中态徽标：灰底 + 白色 M + secondary 色 Λ。 */
internal val MetroBadgeMono: ImageVector = buildMetroBadge(MetroMonoTile, MetroMonoLambda)

/** 选中态徽标：品牌深蓝底 + 白色 M + 品牌红 Λ。 */
internal val MetroBadgeBrand: ImageVector = buildMetroBadge(MetroBrandBlue, MetroBrandRed)
