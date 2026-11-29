package com.yll682.houche.ui.screens.metro

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsSubway
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yll682.houche.R
import com.yll682.houche.core.MetroDirection
import com.yll682.houche.core.MetroLine
import com.yll682.houche.core.MetroTrain
import com.yll682.houche.core.MetroTransferTarget
import com.yll682.houche.core.positionOf
import com.yll682.houche.ui.components.VerticalColumn
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 列车位置条（规格 2.6 / 第三节几何模型）。
 *
 * 格宽 W 由 [rememberStripCell] **按整条线量一次**（站名竖排 + 普通/Bold 两种样式的最大宽度），
 * 与方向、参考站、viewport、位置批次都无关：站心 `x = (i + 0.5)·W`，
 * 车 `x = (p + 0.5)·W`（p 来自 core 的 `positionOf`，按真实 `scale` **连续**变化：
 * 整数是站点，`i − 1 + scale` 是站间进度，不再是「只有整数/半整数」），
 * 视口锚点＝选中站落在视口 78%（官方实测 78.4%）。
 *
 * 车标按 `positionPresentations()` 逐条画，班号由 [arrivalOrdinals] 投影成**到本站先后**：
 * 第 1 班 = 最先到本站那班，已过本站的车不给班号但**照画车标**、标签写「已过」
 * （标签绝对不能消失）。`stackIndex`（core 给的，仍按全线进度序）决定垂直 lane；
 * 消除碰撞只靠错层，**不改 p、不横向挪站**；lane 高度见 [rememberStripLaneHeight]。
 *
 * 与旧版的差别（全部是「照抄」要求）：主线 7dp 实色方角、普通站点没有圆点只有白色箭头、
 * 选中站是三同心圆环 Ø20.7/Ø16.7/Ø8.7、车标 20.7dp 方块且「第N班」在图标下方。
 *
 * 换乘标注：有 `transferTargets` 的站，在**站名下面**竖排一组小徽标（官方基准图：湖滨东路下方
 * 橙「1号线」＋ 青「3号线」两枚），徽标＝[MetroLineBadge] 的缩小档（19.33dp＝官方 58px），
 * 底色用各线路官方色、块内「数字 ＋ 竖排线字」与 tab 徽标同一套画法。标注只占站名下方的
 * **垂直**空间：格宽 W、站心 `x=(i+0.5)·W`、车标的 lane 一律不动，条高不够时整条往下加高。
 *
 * 车标**可点**（第十二轮）：点一下选中这班车，随后点站名就能看「它到该站还要多久」。
 * 命中区在车标这一行（[StripMarkerHitHeight]），站点命中列从这条线**下方**才开始，
 * 两片命中区不重叠，所以点车标不会误切参考站、点站名也不会误选车。
 */
@Composable
internal fun MetroTrainStrip(
    stationCode: String,
    direction: MetroDirection,
    line: MetroLine,
    onSelectStation: (String) -> Unit = {},
    /** 被选中的车标（markerKey）；null = 没选车。位置条据此高亮那一辆。 */
    selectedTrainKey: Int? = null,
    /** 点车标：交出 markerKey 与该车当时的下一站码（markerKey 只是同一批观测内的身份）。 */
    onSelectTrain: (Int, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val cells = direction.stationCodes
    if (cells.isEmpty()) return
    val names = remember(line) { line.liveStations.associate { it.code to it.name } }
    // 换乘目标（数据层 `metroTransfers` 已按官方共站码/changeFlag/坐标过滤过，只用现成结果）：
    // 位置条要把它们写在站名下面。整条线取一次，切站/换向不重算。
    val transfers = remember(line) {
        line.liveStations.associate { it.code to it.transferTargets }
    }
    // selectStation 只认 liveStations 里的站码，别的点上去是死目标，直接不给点击语义。
    val selectable = remember(line) { line.liveStations.map { it.code }.toSet() }
    // metro.json 的官方线路色（深浅模式都不改色值）；主线、箭头、选中站圆环共用一套。
    val tint = officialLineColor(line)
    val palette = officialPalette()
    val type = officialTypography()
    // 站间箭头与选中环的白隙是「卡片色挖空」，不是白色语义：深色下跟着卡片走。
    val cutout = palette.Cutout
    // 6 号线 #92308D 这类深线色压在深卡上只有 2.45:1，补一根 0.6dp 细描边提轮廓（不改色值）。
    val edge = needsLineEdge(tint, palette)
    val scroll = rememberScrollState()
    val scale = LocalDensity.current.density
    val selectedIndex = cells.indexOf(stationCode)

    // 整线测一次的格宽：切站/换向/滚动都不重测（key 里没有它们）。
    val cell = rememberStripCell(line)
    // 位置批次里的全部记录（含已过本站的、位置未知的），错层 lane 仍按 core 的 stackIndex 算；
    // 阈值用默认 1.0 站（保守覆盖同格与半格），只影响 lane，不删记录。
    val presentations = remember(direction) { direction.positionPresentations() }
    // 「到本站先后」投影：第 1 班 = 最先到本站那班；已过本站的车标保留、标签写「已过」。
    // 必须显式用 UI 侧这份 [arrivalOrdinals]：core 的 `stationOrdinals` 是全线进度序口径（含
    // 「已过」也给编号），名字刻意不同，避免再被成员函数静默遮蔽。
    val ordinals = remember(direction, stationCode) { direction.arrivalOrdinals(stationCode) }
    val lanes = presentations.maxOfOrNull { maxOf(it.stackSize, it.stackIndex + 1) }?.coerceAtLeast(1) ?: 1
    // 标签样张取「最大班号」：字号与「已过」相同，行高只跟字号走，不因班号位数变化。
    val laneHeight = rememberStripLaneHeight(
        type.TrainLabel,
        stringResource(R.string.metro_realtime_train_no, ordinals.maxOrdinal.coerceAtLeast(1))
    )
    // 上层 lane 预留的空间：轨道、站名、命中列整体同步下移，最上层不会被裁。
    val stackRoom = laneHeight * (lanes - 1)
    // 车标的无障碍动作说明（描述本身仍是「第N班」，既有断言按它找车标）。
    val markerActionLabel = stringResource(R.string.metro_train_eta_marker_action)

    // 站名块高度按本方向最长的站名算（选中站行距比普通站大 4px，要分开算），
    // 滚动时卡片高度不会跟着名字长短跳。
    val nameInkInset = 3.9.dp
    val namesTop = TrackCenter + StripNameGap - nameInkInset
    // 竖排站名自己的高度（字数 × 该站行距）：换乘标注要贴着**本列**最后一字往下排，
    // 所以按站算，不能只留一个「本方向最长站名」的全局值。
    fun nameHeightOf(code: String): Dp {
        val chars = (names[code]?.codePointCount(0, names[code]!!.length) ?: 0).coerceIn(1, 8)
        val lineHeight = if (code == stationCode) StripNameLineSelected else StripNameLine
        return lineHeight * chars
    }
    val namesHeight = cells.maxOfOrNull { nameHeightOf(it) } ?: StripNameLine
    // 换乘徽标一行的高度＝色块边长，行距＝色块 + 4dp 间隙（基准图 58px + 12px）。
    // 有换乘目标的站，第一枚徽标是**本线自己的**（官方基准图：湖滨东路下方是橙「1号线」+
    // 青「3号线」两枚，本站线在前、换乘目标在后），所以行数＝1 + 目标数。
    fun badgeRowsOf(code: String): Int = (transfers[code]?.size ?: 0).let { if (it == 0) 0 else it + 1 }
    /** 站名块下面要给换乘徽标留的垂直空间：0 行 = 0，否则「间距 + 每行色块 + 行间空隙」。 */
    fun transferRoomOf(code: String): Dp {
        val rows = badgeRowsOf(code)
        if (rows == 0) return 0.dp
        return StripTransferGap + StripTransferBadge * rows + StripTransferBadgeGap * (rows - 1)
    }
    val namesBottom = cells.maxOfOrNull { nameHeightOf(it) + transferRoomOf(it) } ?: namesHeight
    // 格宽 W 与站心完全不参与这里：换乘标注只往下长，条高不够就整体加高（下面的命中列跟着变高）。
    val height = stackRoom + namesTop + namesBottom + 1.5.dp
    // 站点命中区：上沿压在选中环下沿再让 6dp（车标那一行单独给车标点按：车标命中区到
    // [StripMarkerHitHeight] 为止，站点命中列从这条线**下方**才开始，两片不重叠，
    // 点车标不会误切参考站、点站名也不会误选车），下沿到整块底边。
    // 最矮的情况（单字站名）也有 50dp，满足 44dp 下限。
    val hitTop = stackRoom + TrackCenter - StripRingOuter / 2 - 6.dp
    val hitHeight = height - hitTop

    BoxWithConstraints(modifier.fillMaxWidth().clipToBounds()) {
        val viewport = maxWidth
        val contentWidth = cell * cells.size
        // 锚点只跟站序/参考站/视口/格宽走；列车轮询变化刻意不进 key，免得抢用户滚动。
        LaunchedEffect(cells, stationCode, viewport, contentWidth) {
            val anchorDp = when {
                selectedIndex >= 0 -> cell * (selectedIndex + .5f)
                else -> presentations.map { it.stationPosition }.filter { it >= 0 }
                    .maxOrNull()?.let { cell * (it.toFloat() + .5f) }
            }
            if (anchorDp != null) {
                val maxPx = ((contentWidth - viewport).value * scale).roundToInt().coerceAtLeast(0)
                val target = ((anchorDp.value - viewport.value * StripAnchorRatio) * scale)
                    .roundToInt().coerceIn(0, maxPx)
                scroll.scrollTo(target)
            }
        }
        Row(Modifier.horizontalScroll(scroll)) {
            Box(Modifier.width(contentWidth).height(height)) {
                // 主线 + 站间白色箭头 + 选中站圆环，同一张画布上按站心逐个画。
                Canvas(
                    Modifier.width(contentWidth).height(StripRingOuter)
                        .offset(y = stackRoom + TrackCenter - StripRingOuter / 2)
                ) {
                    val cy = size.height / 2f
                    val track = StripTrack.toPx()
                    // 线只画在首站圆心到末站圆心之间，不再往两头多出半格。
                    val trackStart = cell.toPx() * .5f
                    val trackEnd = cell.toPx() * (cells.size - .5f)
                    // 两端做成圆头（整条轨道是胶囊形），一眼看得出起点和终点在哪；
                    // 圆角半径取轨道厚度的一半，跨度不变，仍然严格止于首末站圆心。
                    val trackRadius = CornerRadius(track / 2f, track / 2f)
                    drawRoundRect(tint, topLeft = Offset(trackStart, cy - track / 2f), size = androidx.compose.ui.geometry.Size((trackEnd - trackStart).coerceAtLeast(0f), track), cornerRadius = trackRadius)
                    if (edge) {
                        val w = StripLineEdge.toPx()
                        // 描边用同一个圆心：路径圆角取轨道厚度的一半，描边外沿正好是轨道圆头再外扩 w/2。
                        drawRoundRect(
                            palette.LineEdge,
                            topLeft = Offset(trackStart, cy - track / 2f - w / 2f),
                            size = androidx.compose.ui.geometry.Size((trackEnd - trackStart).coerceAtLeast(0f), track + w),
                            cornerRadius = CornerRadius(track / 2f, track / 2f),
                            style = Stroke(width = w)
                        )
                    }
                    val arrowColor = cutout
                    cells.forEachIndexed { index, _ ->
                        // 首发站和终点站不画箭头（箭头只出现在站与站之间的行驶方向上）。
                        if (index == 0 || index == cells.lastIndex) return@forEachIndexed
                        val x = cell.toPx() * (index + .5f)
                        // 箭杆 21×5px，箭头实心三角 9×18px（基准图实测），尖朝行驶方向。
                        val rodHalf = StripArrowRod.toPx() / 2f
                        val headHalf = StripArrowHead.toPx() / 2f
                        val rodStart = x - StripArrowRodStart.toPx()
                        val rodEnd = x + StripArrowRodEnd.toPx()
                        drawRect(arrowColor, topLeft = Offset(rodStart, cy - rodHalf), size = androidx.compose.ui.geometry.Size(rodEnd - rodStart, rodHalf * 2))
                        val head = Path().apply {
                            moveTo(rodEnd, cy - headHalf)
                            lineTo(x + StripArrowTip.toPx(), cy)
                            lineTo(rodEnd, cy + headHalf)
                            close()
                        }
                        drawPath(head, arrowColor)
                    }
                    if (selectedIndex >= 0) {
                        val cx = cell.toPx() * (selectedIndex + .5f)
                        if (edge) {
                            val w = StripLineEdge.toPx()
                            drawCircle(
                                palette.LineEdge,
                                StripRingOuter.toPx() / 2f + w / 2f,
                                Offset(cx, cy),
                                style = Stroke(width = w)
                            )
                        }
                        drawCircle(tint, StripRingOuter.toPx() / 2f, Offset(cx, cy))
                        drawCircle(cutout, (StripRingOuter / 2 - StripRingWidth).toPx(), Offset(cx, cy))
                        drawCircle(tint, StripRingCore.toPx() / 2f, Offset(cx, cy))
                    }
                }
                // 竖排站名：一字一行，居中于站心；选中站 Bold + 靛蓝 + 行距 65px。
                // 每个站点整列都是命中区（宽一格、从环下方到底边），点一下即切换参考站。
                cells.forEachIndexed { index, code ->
                    val name = names[code].orEmpty()
                    if (name.isBlank()) return@forEachIndexed
                    val active = index == selectedIndex
                    val enabled = code.isNotBlank() && code in selectable
                    val targets = transfers[code].orEmpty()
                    val labels = targets.map { stripTransferLabel(it) }
                    // 徽标序列：本线自己在前，可换乘线路依次在后（官方基准图的两枚：
                    // 橙「1号线」＝本站线，青「3号线」＝换乘目标）。没有换乘目标的站一枚都不画。
                    val badges = if (targets.isEmpty()) emptyList()
                    else listOf(line.id to tint) + targets.map { it.lineId to metroColor(it.color) }
                    // 整列一句话读出来：站名 + 可换乘哪几条线（换乘标注自己不参与无障碍树，
                    // 否则同一列会被读两遍）。换乘标注**不可点**，点它们等于点这一列 → 切参考站。
                    val spoken = if (labels.isEmpty()) name else
                        stringResource(R.string.metro_stop_transfer, name, labels.joinToString("、"))
                    // 换乘标注第一行的 y（相对整条位置条顶）：紧贴**本站**站名块的下沿。
                    val transferTop = stackRoom + namesTop + nameHeightOf(code) + StripTransferGap
                    Box(
                        Modifier.offset(x = cell * index, y = hitTop)
                            .width(cell).height(hitHeight)
                            .clip(StationHitShape)
                            .clickable(enabled = enabled, role = Role.Button) { onSelectStation(code) }
                            .clearAndSetSemantics {
                                contentDescription = spoken
                                selected = active
                            }
                    ) {
                        Row(
                            Modifier.offset(y = stackRoom + namesTop - hitTop).width(cell),
                            horizontalArrangement = Arrangement.spacedBy(StripNameColumnGap, Alignment.CenterHorizontally)
                        ) {
                            verticalNameCellColumns(name).forEach { cells ->
                                VerticalColumn(
                                    cells,
                                    style = if (active) type.StripeNameSelected else type.StripeName,
                                    textAlign = TextAlign.Center,
                                    maxLines = 8
                                )
                            }
                        }
                        // 换乘徽标：一行一枚，竖排逐行排在站名下方（官方基准图就是这个位置）。
                        // 色块底色＝该线路的官方色；块内「数字 ＋ 竖排线字」与 tab 徽标、
                        // 列表里的线路号/换乘徽标是**同一个共享组件**（[MetroLineBadge]），
                        // 字色一律白（官方徽标实测就是白字，浅色底也不例外）。
                        badges.forEachIndexed { row, (digit, fill) ->
                            Box(
                                Modifier.offset(
                                    // 本列 Box 已经按 x = cell·index 摆好，这里只补居中偏移。
                                    x = (cell - StripTransferBadge) / 2,
                                    y = transferTop + (StripTransferBadge + StripTransferBadgeGap) * row - hitTop
                                ).size(StripTransferBadge).clearAndSetSemantics {}
                            ) {
                                MetroLineBadge(StripTransferBadge, digit, fill)
                            }
                        }
                    }
                }
                // 车标：方块图标 + 下方标签。未到站写「第N班」（编号按**到本站先后**，第 4、5 班有就画）；
                // 已过本站的车**照样画车标**，标签用同样字号写「已过」、颜色用次要文字色（不用错误红）——
                // 用户最烦「车标/标签莫名其妙消失」，所以这里绝不因为没班号跳过。
                // 垂直方向按 stackIndex 分 lane：lane 0 贴主线，往上依次是 lane 1、2…，
                // 同一 cluster 的车不会叠在一起；只错层，不改 p、不横向挪站。
                // key 用 core 的全线进度序（同一批观测内唯一，只做动画身份、不显示）：序列重排时位移
                // 跨度会超过 1.5 格，[rememberMarkerCenter] 会直接吸附。
                // 车标**可点**：点一下选中这班车（看它到某站还要多久）。命中区在车标这一行，
                // 与下面的站点命中列不重叠（站名列从 [hitTop] 才开始），所以点车标不会误切参考站。
                ordinals.trains.forEach { train ->
                    val presentation = train.presentation
                    key(train.markerKey) {
                        val fraction = (train.stationPosition - floor(train.stationPosition)).toFloat()
                        val phase = if (fraction > 0.05f && fraction < 0.95f) StripTrainPhase else 0f
                        val centerX = rememberMarkerCenter(
                            cell * (train.stationPosition.toFloat() + .5f - phase), cell
                        )
                        val ordinal = train.ordinal
                        val label = if (ordinal != null) {
                            stringResource(R.string.metro_realtime_train_no, ordinal)
                        } else {
                            stringResource(R.string.metro_realtime_train_passed)
                        }
                        val isSelected = selectedTrainKey != null && selectedTrainKey == train.markerKey
                        Box(
                            Modifier.offset(
                                x = centerX - StripMarkerBox / 2,
                                y = stackRoom - laneHeight * presentation.stackIndex
                            ).width(StripMarkerBox)
                                .heightIn(min = StripMarkerHitHeight)
                                .clickable(
                                    // 无障碍描述仍是「第N班」（既有断言按它找车标）；
                                    // 「可查看到站时间」放在动作说明里，不去改那句描述。
                                    onClickLabel = markerActionLabel,
                                    role = Role.Button
                                ) { onSelectTrain(train.markerKey, presentation.train.nextStationCode) }
                                .semantics {
                                    contentDescription = label
                                    selected = isSelected
                                },
                            contentAlignment = Alignment.TopCenter
                        ) {
                            TrainIcon(tint, isSelected)
                            Text(
                                label,
                                Modifier.align(Alignment.TopCenter)
                                    .offset(x = 2.dp, y = TrainLabelTop).width(StripMarkerBox),
                                style = if (isSelected) type.TrainLabelSelected
                                else if (ordinal != null) type.TrainLabel else type.TrainLabelPassed,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 错层 lane 的高度：`L = max(44dp, ceil(max(图标高, 标签顶+实测标签高) + 4dp))`。
 *
 * 标签高度必须实测（字号随 fontScale 放大后要重算），不能用「行高×1」估。
 * 一层 lane 的可见内容始终是「图标 20.7dp + 下方标签」，44dp 保证 lane 之间不挤。
 */
@Composable
private fun rememberStripLaneHeight(labelStyle: TextStyle, sample: String): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(measurer, labelStyle, sample, density) {
        val labelPx = measurer.measure(AnnotatedString(sample), style = labelStyle, maxLines = 1).size.height
        with(density) {
            val band = maxOf(StripTrainSize.roundToPx(), TrainLabelTop.roundToPx() + labelPx)
            maxOf(StripLaneMin, ceil((band + StripLaneGap.roundToPx()).toFloat()).toDp())
        }
    }
}

/**
 * 位置条站名下方那条换乘标注的字：内置站表的线路号都是 1/2/3/4/6，
 * 数字线路号写成「2号线」（官方也是把线号写在站名下面）；不是数字的线路标识退回线路名。
 *
 * 只用于无障碍那一句话（「吕厝，可换乘 2号线」）：徽标自身不参与无障碍树，
 * 读屏需要文字版的线路名。
 */
@Composable
private fun stripTransferLabel(target: MetroTransferTarget): String {
    val id = target.lineId.trim()
    return if (id.isNotEmpty() && id.length <= 2 && id.all { it in '0'..'9' })
        stringResource(R.string.metro_line_short, id)
    else target.lineName
}

/** 车标上沿到 lane 顶＝0；主线中心 47.5dp，站名 ink 顶 63.5dp（全部来自规格 3.5/3.6）。 */
private val TrackCenter = 47.5.dp

/** 「第N班」ink 顶在 lane 顶下 22.3dp，行盒留 1.4dp 上内边距。 */
private val TrainLabelTop = 18.9.dp

/** 站点命中区的圆角（只裁水波纹，克制一点，不做花哨按压动效）。 */
private val StationHitShape = RoundedCornerShape(6.dp)

/** 车标位移过渡时长：数据更新时 400ms 滑过去，不整格硬跳。 */
private const val MarkerGlideMillis = 400

/** 一次位移超过这么多格就吸附（换方向/换站导致的整条重排，插值会从屏幕一头飞到另一头）。 */
private const val MarkerGlideMaxCells = 1.5f

/**
 * 车标横坐标：数据更新时用 [MarkerGlideMillis] 滑到新位置；跨度超过 [MarkerGlideMaxCells] 格直接吸附。
 *
 * 车标本身没有稳定 ID（`MetroTrain` 只有观测值），所以位移过渡按「同一条 presentation」处理：
 * 位置变了就滑过去，序列重排导致的大跨度由「吸附」兜住，不会出现横穿整条线的假位移。
 */
@Composable
private fun rememberMarkerCenter(target: Dp, cell: Dp): Dp {
    val anim = remember { Animatable(target.value) }
    LaunchedEffect(target) {
        if (abs(target.value - anim.value) > cell.value * MarkerGlideMaxCells) {
            anim.snapTo(target.value)
        } else {
            anim.animateTo(target.value, tween(MarkerGlideMillis, easing = FastOutSlowInEasing))
        }
    }
    return anim.value.dp
}

/** 车标：圆角方块 + 白色列车图形，纯色 = 当前线路的官方色（没有方向三角，2.0.x 起如此）。 */
@Composable
private fun TrainIcon(tint: Color, selected: Boolean = false) {
    val palette = officialPalette()
    Box(
        Modifier.size(StripTrainSize).clip(androidx.compose.foundation.shape.RoundedCornerShape(3.5.dp))
            .background(tint)
            // 选中态：方块内侧描一圈明显的深色环（浅色模式近黑、深色模式白），
            // 任何线路色上都看得清；环画在方块内部，不改方块尺寸，位置条几何一点不动。
            .then(
                if (selected) Modifier.drawBehind {
                    val stroke = StripTrainSelectedRing.toPx()
                    val inset = stroke / 2f
                    drawRoundRect(
                        color = palette.Ink,
                        topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                        size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.5.dp.toPx() - inset),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke)
                    )
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Outlined.DirectionsSubway, null, Modifier.size(15.5.dp), tint = Color.White.copy(alpha = .96f))
    }
}

/** 位置条里单独一班车的显示位置，供测试与调试核对（站点坐标 → 像素中心）。 */
internal fun MetroDirection.stripCenterOf(train: MetroTrain): Float {
    val position = positionOf(train)
    return if (position < 0) -1f else position.toFloat()
}
