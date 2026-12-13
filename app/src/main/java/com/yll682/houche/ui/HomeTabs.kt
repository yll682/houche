package com.yll682.houche.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Subway
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Subway
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import com.yll682.houche.R
import com.yll682.houche.data.TabBarStylePolicy
import com.yll682.houche.ui.components.BusTabFilledIcon
import com.yll682.houche.ui.components.FavoritesTabFilledIcon
import com.yll682.houche.ui.components.MetroTabIcon
import com.yll682.houche.ui.components.SettingsTabFilledIcon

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
    val unselected: @Composable (Color) -> Unit,
    val selected: @Composable (Color) -> Unit
)

// 文案随组合读取资源，图标样式跟随设置与当前主题明暗实时切换。
@Composable
fun homeTabs(): List<HomeTabSpec> {
    val glyph = TabBarStylePolicy.metroGlyph
    val accent = TabBarStylePolicy.accent
    // 依据当前 colorScheme 亮度判断深浅色，确保测试里直接传入 DarkColors 时也能正确匹配。
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f

    return listOf(
        HomeTabSpec(
            label = stringResource(R.string.bus),
            unselected = { color ->
                Icon(Icons.Outlined.DirectionsBus, null, Modifier.fillMaxSize(), tint = color)
            },
            selected = { color ->
                BusTabFilledIcon(accent = accent, color = color, darkTheme = darkTheme)
            }
        ),
        HomeTabSpec(
            label = stringResource(R.string.metro),
            unselected = { color ->
                MetroTabIcon(
                    selected = false,
                    glyph = glyph,
                    accent = accent,
                    color = color,
                    darkTheme = darkTheme
                )
            },
            selected = { color ->
                MetroTabIcon(
                    selected = true,
                    glyph = glyph,
                    accent = accent,
                    color = color,
                    darkTheme = darkTheme
                )
            }
        ),
        HomeTabSpec(
            label = stringResource(R.string.favorites),
            unselected = { color ->
                Icon(Icons.Outlined.StarBorder, null, Modifier.fillMaxSize(), tint = color)
            },
            selected = { color ->
                FavoritesTabFilledIcon(accent = accent, color = color, darkTheme = darkTheme)
            }
        ),
        HomeTabSpec(
            label = stringResource(R.string.settings),
            unselected = { color ->
                Icon(Icons.Outlined.Settings, null, Modifier.fillMaxSize(), tint = color)
            },
            selected = { color ->
                SettingsTabFilledIcon(accent = accent, color = color, darkTheme = darkTheme)
            }
        )
    )
}

// 旧版地铁图标（Material 火车）保留备用。
@Suppress("unused")
private val LegacyMetroIcons = Icons.Outlined.Subway to Icons.Filled.Subway
