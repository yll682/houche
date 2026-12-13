package com.yll682.houche.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.DirectionsBusFilled
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Subway
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Subway
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.yll682.houche.R
import com.yll682.houche.ui.components.MetroBadgeBrand
import com.yll682.houche.ui.components.MetroBadgeMono

// 统一页面索引，避免新增地铁页后导航与页面仍各自沿用旧的三页顺序。
object HomeTab {
    const val BUS = 0
    const val METRO = 1
    const val FAVORITES = 2
    const val SETTINGS = 3
    const val COUNT = 4
}

data class HomeTabSpec(
    val label: String,
    val outlined: ImageVector,
    val filled: ImageVector,
    // 图标自带品牌色时置 true。Icon 的 tint 会把整枚 vector 统一染色，
    // 地铁徽标这种多色图形必须传 Color.Unspecified，否则蓝底/白 M/红 Λ 会糊成一个颜色。
    val keepColors: Boolean = false
)

// 文案随组合读取资源，语言配置变化时导航标签也能同步更新。
@Composable
fun homeTabs(): List<HomeTabSpec> = listOf(
    HomeTabSpec(
        stringResource(R.string.bus),
        Icons.Outlined.DirectionsBus,
        // 选中态用同一枚巴士字形的 filled 版本：外轮廓与轮廓版一致，只是车身填实。
        // Icons.Filled.DirectionsBus 是另一枚实心剪影，一选中就「换了辆车」，与另外三枚不一致。
        Icons.Filled.DirectionsBusFilled
    ),
    HomeTabSpec(
        stringResource(R.string.metro),
        // 地铁 Tab 换成厦门地铁官方徽标（圆角方块 + 白色 M + 红色 Λ）：
        // 未选中是灰白徽标，选中淡入品牌深蓝底 + 品牌红 Λ。
        MetroBadgeMono,
        MetroBadgeBrand,
        keepColors = true
    ),
    HomeTabSpec(
        stringResource(R.string.favorites),
        Icons.Outlined.StarBorder,
        Icons.Filled.Star
    ),
    HomeTabSpec(
        stringResource(R.string.settings),
        Icons.Outlined.Settings,
        Icons.Filled.Settings
    )
)

// 旧版地铁图标（Material 火车）没有删，还留在代码里备用。
// 想把底栏地铁图标换回原来的火车：把上面地铁 Tab 的 outlined/filled 换成
// Icons.Outlined.Subway / Icons.Filled.Subway，并把 keepColors 去掉即可。
@Suppress("unused")
private val LegacyMetroIcons = Icons.Outlined.Subway to Icons.Filled.Subway
