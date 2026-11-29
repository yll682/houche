package com.yll682.houche.ui.components

import com.yll682.houche.ui.screens.metro.verticalNameCellColumns
import com.yll682.houche.ui.screens.metro.verticalNameColumns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 竖排站名的**拆格与排法**规则。
 *
 * 用户反馈：「候车App中竖排文字在遇到符号时（例如括号）显示有误，请修正」。
 * 病根是站名里的括号是半角 ASCII：中文正文里括号该用全角，半角那根细瘦弧线在竖排里
 * 孤零零浮在格子里，看着就像渲染坏了。
 *
 * 规范（维基百科《纵书与横书》）：「引號、括號、書名號、破折號等會旋轉90度書寫。」
 * 所以括号类符号要**顺时针转 90°**，转之前先**归一成全角**。
 */
class VerticalNameTest {

    @Test
    fun bracketedNameSplitsIntoNineCells() {
        val cells = verticalCells("南门兜站(地铁站)")
        assertEquals("9 个码点＝9 格", 9, cells.size)
        assertEquals("整串不能少字（括号在竖排层归一成全角）", "南门兜站（地铁站）", cells.joinToString("") { it.text })
    }

    @Test
    fun halfWidthBracketsBecomeFullWidthAndRotate() {
        val cells = verticalCells("南门兜站(地铁站)")
        assertEquals("半角 ( 归一成全角 （", "（", cells[4].text)
        assertEquals("开括号要顺时针转 90°", VerticalGlyph.OpenBracket, cells[4].glyph)
        assertEquals("半角 ) 归一成全角 ）", "）", cells[8].text)
        assertEquals("闭括号要顺时针转 90°", VerticalGlyph.CloseBracket, cells[8].glyph)
        // 其余 7 格是普通字：一个字都不许变形。
        assertTrue("只有括号两格要变形", cells.filterIndexed { index, _ -> index != 4 && index != 8 }
            .all { it.glyph == VerticalGlyph.Plain })
    }

    @Test
    fun plainNameNeedsNoTransformationSoItKeepsTheFastPath() {
        val cells = verticalCells("第一门医院海沧院区")
        assertEquals("9 个码点＝9 格", 9, cells.size)
        assertTrue("没有特殊符号 → 全部不需要变形（走快路径）",
            cells.all { it.glyph == VerticalGlyph.Plain })
    }

    @Test
    fun fastPathTextIsExactlyTheOldOne() {
        // 快路径必须是「改动前那条 Text」：同一个 \n 串，一个字符都不许差。
        for (name in listOf("第一门医院海沧院区", "地铁林埭SM海沧", "A😀B", "")) {
            val cells = verticalCells(name)
            assertTrue("$name 没有要变形的符号，走快路径", cells.all { it.glyph == VerticalGlyph.Plain })
            assertEquals("快路径的文本必须与旧的 verticalStationName 完全一致：$name",
                verticalStationName(name), cells.joinToString("\n") { it.text })
        }
        assertEquals("南门兜站地铁站", verticalStationName("南门兜站地铁站").replace("\n", ""))
    }

    @Test
    fun onlyTheVerticalRenderingNormalisesBrackets() {
        // 站名原文（接口返回的半角括号）一个字都不许动：横排显示、站名匹配、无障碍朗读都靠它。
        val name = "南门兜站(地铁站)"
        assertTrue("原文里的半角括号保持半角", name.contains('('))
        // 只有竖排渲染层归一成全角。
        assertFalse("竖排渲染层归一成全角", verticalCells(name).joinToString("") { it.text }.contains('('))
    }

    @Test
    fun surrogatePairIsNotSplitIntoTwoCells() {
        // emoji 是代理对，按码点切才不会劈成两格。
        assertEquals(3, verticalCells("A😀B").size)
        assertEquals("😀", verticalCells("A😀B")[1].text)
    }

    @Test
    fun emptyNameHasNoCells() {
        assertEquals(0, verticalCells("").size)
    }

    @Test
    fun everyHalfWidthBracketIsNormalised() {
        val cells = verticalCells("([{)]}")
        assertEquals(listOf("（", "［", "｛", "）", "］", "｝"), cells.map { it.text })
        assertEquals(
            listOf(
                VerticalGlyph.OpenBracket, VerticalGlyph.OpenBracket, VerticalGlyph.OpenBracket,
                VerticalGlyph.CloseBracket, VerticalGlyph.CloseBracket, VerticalGlyph.CloseBracket
            ),
            cells.map { it.glyph }
        )
    }

    @Test
    fun fullWidthBracketsAreClassifiedBySide() {
        val open = verticalCells("（）［］｛｝〈〉《》「」『』【】〔〕〖〗")
        assertEquals("10 对全角括号＝20 格", 20, open.size)
        assertEquals(10, open.count { it.glyph == VerticalGlyph.OpenBracket })
        assertEquals(10, open.count { it.glyph == VerticalGlyph.CloseBracket })
        // 开括号是左边那批，闭括号是右边那批。
        assertEquals(VerticalGlyph.OpenBracket, open[0].glyph)
        assertEquals(VerticalGlyph.CloseBracket, open[1].glyph)
    }

    @Test
    fun punctuationGoesToTheCornerOfTheCell() {
        // 纵书规范：句读在方块的右上角。不旋转，只挪位置。
        val cells = verticalCells("，。、")
        assertTrue(cells.all { it.glyph == VerticalGlyph.Corner })
        assertEquals(listOf("，", "。", "、"), cells.map { it.text })
    }

    @Test
    fun ordinaryTextIsNeverTouched() {
        val cells = verticalCells("地铁2号线A区-南门兜站")
        assertTrue("普通字/数字/字母/连字符都原样", cells.all { it.glyph == VerticalGlyph.Plain })
        assertEquals("地铁2号线A区-南门兜站", cells.joinToString("") { it.text })
    }

    @Test
    fun metroColumnsAreEightCellsEachCutFromTheStart() {
        // 地铁位置条的分列规则：每 8 格一列、从头切 —— 必须与旧的 verticalNameColumns 完全一致，
        // 否则同一个站名在两条线上会排成不一样的列数。
        val name = "南门兜站(地铁站)海沧"
        val cells = verticalCells(name)
        assertEquals("每 8 格一列、从头切", listOf(8, 3), cells.chunked(8).map { it.size })
        assertEquals(
            "地铁条用的格子函数必须与旧的分列一致（同样按 8 格切）",
            verticalNameColumns(name).map { it.lines().size },
            verticalNameCellColumns(name).map { it.size }
        )
        // 没有要变形的符号时，格子拼出来的文本与旧的分列字符串**逐字相同**。
        val plain = "地铁林埭SM海沧大道"
        assertEquals(
            "快路径的文本必须与旧的 verticalNameColumns 完全一致",
            verticalNameColumns(plain),
            verticalCells(plain).chunked(8).map { column -> column.joinToString("\n") { it.text } }
        )
    }

    @Test
    fun bracketShiftIsRelativeToFontSize() {
        // 偏移量按 em 给（相对字号），不能写死成 px/dp。
        assertTrue("开括号偏移在 0.15~0.25em 之间", BracketShiftEm in 0.15f..0.25f)
        assertTrue("句读横移在 0.3~0.6em 之间", CornerShiftXEm in 0.3f..0.6f)
        assertTrue("句读纵移在 0.3~0.6em 之间", CornerShiftYEm in 0.3f..0.6f)
        assertFalse("偏移不能是 0（那样字形会飘）", BracketShiftEm == 0f)
    }
}