package com.yll682.houche.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/**
 * 竖排站名：**一码点一格**，遇到括号等符号按中文纵书规范排。
 *
 * 用户反馈：「候车App中竖排文字在遇到符号时（例如括号）显示有误，请修正」。
 * 病根是站名里的括号是**半角 ASCII**：半角括号在中文里本就不该出现（全角才对），
 * 笔画又细，竖排里孤零零一根小弧线浮在格子里，看着就像渲染坏了。
 *
 * 规范（维基百科《纵书与横书》「標點符號」一节）：
 * 「引號、括號、書名號、破折號等會旋轉90度書寫。」
 *
 * ## 怎么转？旋转 + 偏移（**不是**换 Unicode 竖排字形）
 *
 * 把整条 `Text` 绕**格子中心**顺时针转 90°，开括号的弧口原来朝右 → 转完朝下（`︵` 形，
 * 罩住下面的内容），闭括号转完朝上（`︶` 形，托住上面的内容）；再按字号挪一点，
 * 让弧线落在与汉字**同一条墨迹带**上（Noto Sans CJK SC 实测：全角 `（` 的墨迹中心在
 * em 框的 0.824em、`）` 在 0.175em，汉字在 0.5em；三者的墨迹相对基线都是 +0.38em）。
 *
 * **为什么不用 Unicode 的竖排字形（︵ U+FE35 那一套）？**
 * 那些字形的墨迹是贴在 **em 框下沿**（基线处）的；可 Compose 横向行盒里基线只落在行盒上部，
 * em 框下沿远在字身带上方 → 换过去弧线会浮到格子上沿，跟汉字的墨迹带对不齐。
 * 旋转方案转完，弧线正好落在汉字那条带子上（截图里逐像素量过）。
 *
 * ## 三条硬规矩
 *
 * 1. **快路径一个像素都不许变**：站名里没有要变形的符号时，还是**一条 `Text` 画 `\n` 串**
 *    （与改动前完全同一份画法、同一份字符串），含特殊符号的站名才走慢路径。
 * 2. **修饰符顺序**必须是 `Modifier.offset(y = …).rotate(90f)`：offset 在外、rotate 在内，
 *    写反了偏移会被一起转 90°。
 * 3. **只改竖排渲染层**：core 数据模型里的站名原文（接口返回的半角括号）一个字都不动，
 *    横排显示、站名匹配、缓存键、无障碍朗读继续用原文。
 */

/** 一格的排法。 */
internal enum class VerticalGlyph {
    /** 普通字（汉字、字母、数字、其余符号）：原样，不变形。 */
    Plain,

    /** 开括号：顺时针转 90°（弧口朝下，罩住下面的内容），再往上挪一点才在格子里居中。 */
    OpenBracket,

    /** 闭括号：顺时针转 90°（弧口朝上，托住上面的内容），再往下挪一点才在格子里居中。 */
    CloseBracket,

    /** 句读（`，。、`）：不旋转，挪到格子的右上角（纵书规范：句读在方块的右上角）。 */
    Corner
}

/** 竖排的一格：一个码点 + 它该怎么排。 */
internal data class VerticalCell(
    /** 这一格显示的字符（半角括号已归一成全角）。 */
    val text: String,
    /** 这一格的排法。 */
    val glyph: VerticalGlyph
)

/** 半角括号 → 全角：中文正文里的括号用全角，半角那根细瘦弧线正是「像渲染坏了」的元凶。 */
private val HalfWidthBrackets = mapOf(
    '(' to '（',
    ')' to '）',
    '[' to '［',
    ']' to '］',
    '{' to '｛',
    '}' to '｝'
)

/** 全角开括号（弧口朝右的那一半，转完朝下）。 */
private const val OpenBrackets = "（［｛〈《「『【〔〖"

/** 全角闭括号。 */
private const val CloseBrackets = "）］｝〉》」』】〕〗"

/** 句读：纵书时放在格子的右上角。 */
private const val CornerMarks = "，。、"

/**
 * 把站名按**码点**拆成一格一格，并给出每格的排法。
 *
 * 按码点切（沿用 `String.codePoints()`）：代理对（emoji）不会被劈成两格。
 * 半角括号在这里**归一成全角**（只影响竖排渲染，不动站名原文）。
 */
internal fun verticalCells(name: String): List<VerticalCell> =
    name.codePoints().toArray().map { codePoint ->
        val chars = Character.toChars(codePoint)
        val text = String(chars)
        val c = chars[0]
        val full = HalfWidthBrackets[c]
        when {
            full != null -> VerticalCell(
                full.toString(),
                if (full in OpenBrackets) VerticalGlyph.OpenBracket else VerticalGlyph.CloseBracket
            )
            c in OpenBrackets -> VerticalCell(text, VerticalGlyph.OpenBracket)
            c in CloseBrackets -> VerticalCell(text, VerticalGlyph.CloseBracket)
            c in CornerMarks -> VerticalCell(text, VerticalGlyph.Corner)
            else -> VerticalCell(text, VerticalGlyph.Plain)
        }
    }

/**
 * 开/闭括号顺时针转 90° 之后，字身会偏到格子的一侧：开括号落到偏下、闭括号落到偏上。
 * 往回挪这么多个 em，弧线才和汉字落在同一条墨迹带（相对字号，随字号缩放）。
 *
 * **0.25em 是实测出来的**：这个字体（Noto Sans CJK SC）把全角 `（` 的字身画在 em 框里
 * 偏右 0.31em 的位置、`）` 偏左 0.33em，转 90° 后正好落到格子中线下方/上方；
 * 简报给的 0.15~0.25em 取上限 0.25em，残余 ≤3px（0.08em），肉眼是居中的。
 */
internal const val BracketShiftEm = 0.25f

/** 句读挪到格子右上角：横向 +0.45em、纵向 −0.5em。 */
internal const val CornerShiftXEm = 0.45f
internal const val CornerShiftYEm = 0.5f

/**
 * 竖排一列（一个码点一格）。
 *
 * - **快路径**：整列没有要变形的符号 → 还是**一条 `Text` 画 `\n` 串**，与改动前逐像素一致。
 * - **慢路径**：一格一个单元上下堆叠；括号顺时针转 90°，句读挪到右上角。
 *   每格高度＝原来的行高，字形水平居中（窄字形也不左靠）。
 */
@Composable
internal fun VerticalColumn(
    cells: List<VerticalCell>,
    modifier: Modifier = Modifier,
    style: TextStyle,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE
) {
    if (cells.isEmpty()) return
    if (cells.all { it.glyph == VerticalGlyph.Plain }) {
        // 快路径：整列都是普通字，一条 Text 画 \n 串（与改动前**完全同一份画法**，一个像素都不许变）。
        Text(
            cells.joinToString("\n") { it.text },
            modifier,
            color = color,
            fontWeight = fontWeight,
            textAlign = textAlign,
            maxLines = maxLines,
            style = style
        )
        return
    }

    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    // 慢路径要按「这一列画出来有多宽多高」摆格子：宽度＝最宽的一格（窄字形也居中，不左靠），
    // 高度＝整列的行高总和（与快路径同高，位置条不会因为多了括号而跳动）。
    val layout = measurer.measure(
        AnnotatedString(cells.joinToString("\n") { it.text }),
        style = style.merge(TextStyle(color = color, fontWeight = fontWeight)),
        maxLines = maxLines
    )
    val columnWidth = with(density) { layout.size.width.toDp() }
    val columnHeight = with(density) { layout.size.height.toDp() }
    val cellHeight = with(density) {
        (if (style.lineHeight == TextUnit.Unspecified) style.fontSize else style.lineHeight).toDp()
    }
    // 末格矮一点，整列高度正好等于快路径那条 Text 的高度（首末行的行高裁剪照旧）。
    val lastCellHeight = columnHeight - cellHeight * (cells.size - 1)
    val shift = em(style, density, BracketShiftEm)
    val cornerX = em(style, density, CornerShiftXEm)
    val cornerY = em(style, density, CornerShiftYEm)

    Column(modifier.width(columnWidth)) {
        cells.forEachIndexed { index, cell ->
            val plain = cell.glyph == VerticalGlyph.Plain
            Box(
                Modifier.width(columnWidth).height(if (index == cells.lastIndex) lastCellHeight else cellHeight),
                // 普通字贴格子上沿（与快路径那条 Text 的行盒位置一致，一个像素都不许差）；
                // 要变形的字居中放，旋转才是绕着**格子**中心转的。
                contentAlignment = if (plain) Alignment.TopCenter else Alignment.Center
            ) {
                Text(
                    cell.text,
                    when (cell.glyph) {
                        VerticalGlyph.Plain -> Modifier
                        // 顺序不能反：offset 在外、rotate 在内；写反了偏移会被一起转 90°。
                        VerticalGlyph.OpenBracket -> Modifier.offset(y = -shift).rotate(90f)
                        VerticalGlyph.CloseBracket -> Modifier.offset(y = shift).rotate(90f)
                        VerticalGlyph.Corner -> Modifier.offset(x = cornerX, y = -cornerY)
                    },
                    color = color,
                    fontWeight = fontWeight,
                    textAlign = textAlign,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Visible,
                    style = style
                )
            }
        }
    }
}

/** 竖排一列（直接给站名）：[VerticalColumn] 的字符串版本。 */
@Composable
internal fun VerticalText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE
) = VerticalColumn(
    cells = verticalCells(text),
    modifier = modifier,
    style = style,
    color = color,
    fontWeight = fontWeight,
    textAlign = textAlign,
    maxLines = maxLines
)

/** 相对字号的一个比例（em）换算成 dp：随字号与系统字号缩放一起变。 */
private fun em(style: TextStyle, density: Density, ratio: Float): Dp =
    with(density) { (style.fontSize * ratio).toDp() }