package com.yll682.houche

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.data.MetroTabGlyph
import com.yll682.houche.data.TabBarAccent
import com.yll682.houche.data.TabBarStylePolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TabBarStylePolicyTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("houche_tab_style", Context.MODE_PRIVATE).edit().clear().commit()
        TabBarStylePolicy.init(context)
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("houche_tab_style", Context.MODE_PRIVATE).edit().clear().commit()
        TabBarStylePolicy.init(context)
    }

    @Test
    fun defaultsToOutlinedAndSubtleAccent() {
        assertEquals(MetroTabGlyph.OUTLINED, TabBarStylePolicy.metroGlyph)
        assertEquals(TabBarAccent.SUBTLE, TabBarStylePolicy.accent)
    }

    @Test
    fun persistsMetroGlyphAndAccentAcrossInit() {
        TabBarStylePolicy.setMetroGlyph(MetroTabGlyph.FILLED)
        TabBarStylePolicy.setAccent(TabBarAccent.MONO)
        assertEquals(MetroTabGlyph.FILLED, TabBarStylePolicy.metroGlyph)
        assertEquals(TabBarAccent.MONO, TabBarStylePolicy.accent)

        TabBarStylePolicy.init(context)
        assertEquals(MetroTabGlyph.FILLED, TabBarStylePolicy.metroGlyph)
        assertEquals(TabBarAccent.MONO, TabBarStylePolicy.accent)
    }

    @Test
    fun fallsBackToDefaultsOnUnknownStoredValues() {
        context.getSharedPreferences("houche_tab_style", Context.MODE_PRIVATE)
            .edit()
            .putString("metro_glyph", "unknown_value")
            .putString("accent", "legacy")
            .commit()

        TabBarStylePolicy.init(context)
        assertEquals(MetroTabGlyph.OUTLINED, TabBarStylePolicy.metroGlyph)
        assertEquals(TabBarAccent.SUBTLE, TabBarStylePolicy.accent)
    }
}
