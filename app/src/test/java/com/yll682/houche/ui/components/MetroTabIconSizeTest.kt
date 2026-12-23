package com.yll682.houche.ui.components

import com.yll682.houche.data.MetroTabGlyph
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.min

class MetroTabIconSizeTest {
    @Test
    fun allStatesRenderWithIdenticalOuterWidthAndCenter() {
        val canvasSizes = listOf(24f, 26f)
        for (canvasSize in canvasSizes) {
            val renderedWidths = mutableListOf<Float>()
            for (glyph in MetroTabGlyph.entries) {
                for (selected in listOf(false, true)) {
                    val vp = metroTabViewport(selected = selected, glyph = glyph)
                    val centerX = vp.left + vp.width / 2f
                    val centerY = vp.top + vp.height / 2f
                    assertEquals(METRO_PATH_CENTER_X, centerX, 1e-3f)
                    assertEquals(METRO_PATH_CENTER_Y, centerY, 1e-3f)

                    val scale = min(canvasSize / vp.width, canvasSize / vp.height)
                    val strokeAllowance = if (!selected && glyph == MetroTabGlyph.OUTLINED) {
                        METRO_OUTLINE_STROKE_WIDTH
                    } else {
                        0f
                    }
                    renderedWidths.add((METRO_PATH_WIDTH + strokeAllowance) * scale)
                }
            }

            val baseline = renderedWidths.first()
            renderedWidths.forEach { width ->
                assertEquals(baseline, width, 1e-3f)
            }
        }
    }
}
