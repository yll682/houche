package com.yll682.houche.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 底栏地铁图标形态：空心描边（A）或无框实心剪影（B）。 */
enum class MetroTabGlyph(val key: String) {
    OUTLINED("outlined"),
    FILLED("filled");

    companion object {
        fun fromKey(key: String?): MetroTabGlyph =
            entries.firstOrNull { it.key == key } ?: OUTLINED
    }
}

/** 底栏选中态配色：克制点缀或纯单色蓝。 */
enum class TabBarAccent(val key: String) {
    SUBTLE("subtle"),
    MONO("mono");

    companion object {
        fun fromKey(key: String?): TabBarAccent =
            entries.firstOrNull { it.key == key } ?: SUBTLE
    }
}

/** 底栏图标样式设置：立即更新 Compose 状态并持久化到 SharedPreferences。 */
object TabBarStylePolicy {
    private const val PREFS_NAME = "houche_tab_style"
    private const val KEY_METRO_GLYPH = "metro_glyph"
    private const val KEY_ACCENT = "accent"

    private var _metroGlyph by mutableStateOf(MetroTabGlyph.OUTLINED)
    val metroGlyph: MetroTabGlyph get() = _metroGlyph

    private var _accent by mutableStateOf(TabBarAccent.SUBTLE)
    val accent: TabBarAccent get() = _accent

    private var store: SharedPreferences? = null

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        store = prefs
        _metroGlyph = MetroTabGlyph.fromKey(prefs.getString(KEY_METRO_GLYPH, null))
        _accent = TabBarAccent.fromKey(prefs.getString(KEY_ACCENT, null))
    }

    fun setMetroGlyph(value: MetroTabGlyph) {
        _metroGlyph = value
        store?.edit()?.putString(KEY_METRO_GLYPH, value.key)?.apply()
    }

    fun setAccent(value: TabBarAccent) {
        _accent = value
        store?.edit()?.putString(KEY_ACCENT, value.key)?.apply()
    }
}
