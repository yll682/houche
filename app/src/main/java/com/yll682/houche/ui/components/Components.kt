@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.yll682.houche.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.roundToInt
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yll682.houche.R
import com.yll682.houche.core.Arrival
import com.yll682.houche.core.LineSummary
import com.yll682.houche.ui.UiState
import com.yll682.houche.ui.theme.BadgeShape
import com.yll682.houche.ui.theme.Capsule
import com.yll682.houche.ui.theme.CardShape
import com.yll682.houche.ui.theme.FieldShape
import com.yll682.houche.ui.theme.ArrivedGreen
import com.yll682.houche.ui.theme.HeaderBottom
import com.yll682.houche.ui.theme.HeaderBottomDark
import com.yll682.houche.ui.theme.HeaderTop
import com.yll682.houche.ui.theme.HeaderTopDark
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 触控区不小于 48dp，并补上无障碍标签。 */
fun Modifier.touch(label: String) = this.heightIn(min = 48.dp).semantics { contentDescription = label }

/** Opaque reading surfaces; translucent controls stay inside navigation chrome. */
@Composable fun headerGradient(): Brush = Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surface))

@Composable fun HeaderSurface(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(if (isSystemInDarkTheme()) Color(0xFF242D39) else MaterialTheme.colorScheme.surface).statusBarsPadding(), content = content)
}

@Composable fun HeaderIcon(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    TelegramIconButton(onClick, label, enabled) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .4f))
    }
}

@Composable fun ActionIcon(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    TelegramIconButton(onClick, label, enabled) { Icon(icon, label, tint = if (enabled) tint else tint.copy(alpha = .38f)) }
}

/** One physical pixel, independent of logical density. */
@Composable fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(with(LocalDensity.current) { 1f.toDp() }).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f)))
}

/** Grouped 16dp surface, with no repeated outlines. */
@Composable fun CardSurface(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val border: BorderStroke? = null
    if (onClick != null) Surface(onClick, modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surface, border = border) { Column(content = content) }
    else Surface(modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surface, border = border) { Column(content = content) }
}

/** 线路号徽章。数字等宽，长线路名会整体缩小到两行以内。 */
@Composable fun LineBadge(name: String, large: Boolean = false) {
    val style = if (large) MaterialTheme.typography.displayMedium else MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    Box(
        Modifier
            .widthIn(max = if (large) 160.dp else 88.dp)
            .defaultMinSize(minWidth = if (large) 80.dp else 48.dp, minHeight = if (large) 72.dp else 48.dp)
            .clip(if (large) BadgeShape else MaterialTheme.shapes.extraSmall)
            .background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = if (large) 20.dp else 8.dp, vertical = if (large) 14.dp else 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(name, style = style, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun meaningful(text: String?): String? {
    val value = text?.trim().orEmpty()
    if (value.isEmpty()) return null
    if (value.replace(" ", "").all { it == '-' || it == '—' || it == '一' }) return null
    return value
}

private fun arrivalLike(text: String) = text.contains("到站") || text.contains("进站") || text.contains("即将到达")

/**
 * 到站信息只保留一条主信息，副信息仅在确实补充新内容时出现。
 * 上游常同时给「已到站」和「即将到站」，这类重复必须合并，不能两行都说同一件事。
 */
@Composable fun arrivalParts(arrival: Arrival?): Pair<String, String?> {
    if (arrival == null) return stringResource(R.string.arrival_unknown) to null
    val status = meaningful(arrival.statusText)
    val time = meaningful(arrival.timeText)
    val stations = arrival.remainingStations
    val departure = meaningful(arrival.nextDeparture)

    if (arrival.waiting || (departure != null && (stations == null || stations <= 0))) {
        return (departure?.let { stringResource(R.string.planned, it) } ?: stringResource(R.string.waiting)) to null
    }
    if (stations != null && stations <= 0) return stringResource(R.string.arrived) to null
    if (stations != null) {
        val secondary = when {
            time != null && !arrivalLike(time) -> time
            meaningful(arrival.distanceText) != null -> meaningful(arrival.distanceText)
            else -> null
        }
        return stringResource(R.string.remaining, stations) to secondary
    }
    val primary = status ?: time ?: stringResource(R.string.arrival_unknown)
    val secondary = if (status != null && time != null && time != status && !(arrivalLike(status) && arrivalLike(time))) time else null
    return primary to secondary
}

@Composable fun arrivalLabel(arrival: Arrival?): String = arrivalParts(arrival).first

/** 右侧到站列：宽度固定，单行省略，避免把行高撑起来。 */
@Composable fun arrivalColor(arrival: Arrival?): Color = when {
    arrival == null || arrival.waiting -> MaterialTheme.colorScheme.outline
    arrival.remainingStations?.let { it <= 0 } == true || arrival.statusText == stringResource(R.string.arrived) ->
        if (isSystemInDarkTheme()) Color(0xFF35C79A) else ArrivedGreen
    arrival.remainingStations == 1 || arrival.statusText.contains(stringResource(R.string.arriving_soon)) || arrival.timeText.contains(stringResource(R.string.arriving_soon)) -> MaterialTheme.colorScheme.tertiary
    arrival.remainingStations != null -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.outline
}

@Composable fun ArrivalText(arrival: Arrival?, large: Boolean = false) {
    val (primary, secondary) = arrivalParts(arrival)
    val color = arrivalColor(arrival)
    Column(horizontalAlignment = Alignment.End) {
        TelegramText(primary, style = (if (large) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium).copy(fontFeatureSettings = "tnum"),
            color = color, duration = if (primary.any(Char::isDigit)) 150 else 320, amplitude = if (primary.any(Char::isDigit)) 1f else .3f)
        secondary?.let {
            TelegramText(it, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable fun distanceLabel(distance: Double?): String = when {
    distance == null -> stringResource(R.string.distance_unknown)
    distance >= 1000 -> stringResource(R.string.distance_km, distance / 1000)
    else -> stringResource(R.string.distance_m, distance.toInt())
}

@Composable fun DistanceChip(distance: Double?) {
    Text(
        distanceLabel(distance),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1
    )
}

/** 小号信息胶囊，用于站台数量、分组计数等辅助信息。 */
@Composable fun MetaPill(text: String, emphasised: Boolean = false, tint: Color? = null) {
    Surface(
        shape = Capsule,
        color = tint?.copy(alpha = .10f) ?: if (emphasised) MaterialTheme.colorScheme.primary.copy(alpha = .10f) else MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Text(
            text,
            Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            color = tint ?: if (emphasised) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable fun LoadingSkeleton(cards: Int = 3) {
    val transition = rememberInfiniteTransition(label = "加载微光")
    val alpha by transition.animateFloat(.4f, .9f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "透明度")
    val loadingLabel = stringResource(R.string.loading)
    val bar = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = alpha)
    Column(
        Modifier.fillMaxWidth().semantics { contentDescription = loadingLabel }.padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 骨架照真实卡片画：白底 + 细描边 + 内部文字条，数量由调用方给。
        // 首页给 5 张把首屏填满，否则定位中会露出大片空白。
        repeat(cards) { index ->
            Column(
                Modifier.fillMaxWidth().height(if (index == 0) 92.dp else 138.dp).clip(CardShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CardShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Box(Modifier.fillMaxWidth(if (index == 0) .38f else .54f).height(16.dp).clip(Capsule).background(bar))
                Box(Modifier.fillMaxWidth(.92f).height(13.dp).clip(Capsule).background(bar))
                Box(Modifier.fillMaxWidth(.88f).height(13.dp).clip(Capsule).background(bar))
                if (index > 0) Box(Modifier.fillMaxWidth(.7f).height(13.dp).clip(Capsule).background(bar))
            }
        }
    }
}

/** 错误就地显示，不清空已有内容。 */
@Composable fun ErrorCard(message: String?, retry: () -> Unit) {
    Surface(shape = CardShape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = .35f))) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(10.dp))
            if (!message.isNullOrBlank()) {
                Text(
                    message.take(120),
                    Modifier.weight(1f).semantics { contentDescription = message },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            } else Spacer(Modifier.weight(1f))
            TextButton(retry, Modifier.touch(stringResource(R.string.retry))) { Text(stringResource(R.string.retry)) }
        }
    }
}

@Composable fun EmptyState(title: String, action: String? = null, onClick: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).clip(Capsule).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Outlined.DirectionsBus, title, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        action?.let {
            Spacer(Modifier.height(20.dp))
            Button(onClick, Modifier.touch(it), shape = Capsule, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp)) { Text(it) }
        }
    }
}

/** 计数紧跟标题，保持辅助层级。 */
@Composable fun SectionHeader(title: String, count: Int? = null, suffix: String? = null) {
    // 计数紧跟标题，避免右侧孤立的数字看起来像另一个条目。
    val base = if (count == null) title else stringResource(R.string.group_count, title, count)
    val text = if (suffix.isNullOrBlank()) base else "$base · $suffix"
    Text(
        text,
        Modifier.fillMaxWidth().padding(top = 8.dp),
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable fun PullToRefresh(refreshing: Boolean, onRefresh: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    PullToRefreshBox(refreshing, onRefresh, Modifier.fillMaxSize(), content = content)
}

@Composable fun <T> StateFeedback(state: UiState<T>, cards: Int = 3, retry: () -> Unit) {
    when (state) {
        is UiState.Loading -> LoadingSkeleton(cards)
        is UiState.Error -> ErrorCard(state.message, retry)
        else -> Unit
    }
}

/** Shared 56dp semantic title bar and system inset handling. */
@Composable fun Page(title: String, back: () -> Unit, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            HeaderSurface {
                Row(
                    Modifier.fillMaxWidth().height(56.dp).padding(start = 2.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HeaderIcon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), back)
                    Text(
                        title,
                        Modifier.weight(1f).padding(start = 2.dp),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    actions()
                }
            }
        },
        content = content
    )
}

/**
 * 滑动胶囊标签：白底 16dp 圆角容器、高 48dp；选中指示块 40dp 高、14dp 圆角、四周内缩 4dp，
 * 位置按 200ms CubicBezier(0.23,1,0.32,1) 滑动；选中字色 200ms 渐变。
 *
 * [tints] 为空时指示块与选中字取 App 主题色；传入时按下标取色（地铁顶部线路切换用线路官方色）。
 * 标签放不下时可横向滚动，选中项自动滚到可见位置；[longPressDrag] 可启用长按拖动选择。
 */
@Composable fun CapsuleTabs(
    labels: List<String>, selected: Int, select: (Int) -> Unit,
    modifier: Modifier = Modifier, tints: List<Color>? = null,
    padding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    longPressDrag: Boolean = false
) {
    if (labels.isEmpty()) return
    val labelStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = LocalDensity.current
    val widest = remember(labels, labelStyle) {
        labels.maxOf { measurer.measure(androidx.compose.ui.text.AnnotatedString(it), labelStyle, maxLines = 1).size.width }
    }
    val scroll = rememberScrollState()
    val index = selected.coerceIn(0, labels.lastIndex)
    val primary = MaterialTheme.colorScheme.primary
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    // 线路色当文字：浅色线路（亮度 > 0.25）在亮色主题的白底上压深 25%，保证可读。
    fun textTint(i: Int): Color {
        val base = tints?.getOrNull(i) ?: return primary
        return if (!darkTheme && base.luminance() > 0.25f) lerp(base, Color.Black, 0.25f) else base
    }
    BoxWithConstraints(modifier.fillMaxWidth().padding(padding)) {
        val cell = maxOf(with(density) { widest.toDp() } + 32.dp, 72.dp, maxWidth / labels.size)
        val cellPx = with(density) { cell.toPx() }
        val fits = cell * labels.size <= maxWidth + 0.5.dp
        // 拖动选择（仿 Telegram 标签条）：手指在条上横拖，指示块跟手（不带动画）；
        // 每跨过一个标签震一下（TextHandleMove）；松手选中最近的标签，取消则不切换。
        val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        var dragPos by remember { mutableStateOf<Float?>(null) }
        val maxPos = cellPx * (labels.size - 1)
        val dragIndex = dragPos?.let { (it / cellPx).roundToInt().coerceIn(0, labels.lastIndex) }
        val shown = dragIndex ?: index
        val target = dragPos?.let { with(density) { it.toDp() } } ?: (cell * index)
        val indicatorX by androidx.compose.animation.core.animateDpAsState(
            target + 4.dp,
            if (dragPos != null) androidx.compose.animation.core.snap() else tween(200, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)),
            label = "标签指示器"
        )
        val indicator = tints?.getOrNull(shown) ?: MaterialTheme.colorScheme.primary
        val draggingOverflow = !fits && longPressDrag && dragPos != null
        LaunchedEffect(index, cell, draggingOverflow) {
            if (draggingOverflow) return@LaunchedEffect
            val targetPx = with(density) { (cell * index).roundToPx() }
            val viewport = with(density) { maxWidth.roundToPx() }
            scroll.animateScrollTo((targetPx - (viewport - with(density) { cell.roundToPx() }) / 2).coerceAtLeast(0))
        }
        val latestIndex by rememberUpdatedState(index)
        val latestSelect by rememberUpdatedState(select)
        val drag = if (fits && labels.size > 1) Modifier.pointerInput(labels.size, cellPx) {
            var last = -1
            detectHorizontalDragGestures(
                onDragStart = { start ->
                    dragPos = (start.x - cellPx / 2).coerceIn(0f, maxPos)
                    last = latestIndex
                },
                onDragEnd = {
                    val pick = dragPos?.let { (it / cellPx).roundToInt().coerceIn(0, labels.lastIndex) }
                    dragPos = null
                    if (pick != null && pick != latestIndex) latestSelect(pick)
                },
                onDragCancel = { dragPos = null },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    val next = ((dragPos ?: 0f) + amount).coerceIn(0f, maxPos)
                    dragPos = next
                    val nearest = (next / cellPx).roundToInt().coerceIn(0, labels.lastIndex)
                    if (nearest != last) { last = nearest; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove) }
                }
            )
        } else if (!fits && longPressDrag && labels.size > 1) Modifier.pointerInput(labels.size, cellPx, fits, longPressDrag) {
            coroutineScope {
                awaitEachGesture {
                    // 长按前只观察，不消费事件，让普通横拖仍由 horizontalScroll 处理。
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                    var fingerX = start.position.x
                    var last = latestIndex
                    fun updateDrag() {
                        // pointerInput 位于 horizontalScroll 外，x 是视口坐标；
                        // dragPos 沿用指示块左端坐标，减半格使指示块中心跟手。
                        val next = (fingerX + scroll.value - cellPx / 2).coerceIn(0f, maxPos)
                        dragPos = next
                        val nearest = (next / cellPx).roundToInt().coerceIn(0, labels.lastIndex)
                        if (nearest != last) {
                            last = nearest
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        }
                    }
                    updateDrag()
                    val autoScroll = launch(start = CoroutineStart.UNDISPATCHED) {
                        // 接管期间持有滚动，停止已有居中动画；即使手指静止，也逐帧重算目标。
                        scroll.scroll(MutatePriority.UserInput) {
                            val edge = minOf(cellPx / 2, size.width / 2f).coerceAtLeast(1f)
                            var previousFrame = withFrameNanos { it }
                            while (isActive) {
                                val frame = withFrameNanos { it }
                                val seconds = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, .05f)
                                previousFrame = frame
                                val direction = when {
                                    fingerX < edge -> ((fingerX - edge) / edge).coerceAtLeast(-1f)
                                    fingerX > size.width - edge -> ((fingerX - size.width + edge) / edge).coerceAtMost(1f)
                                    else -> 0f
                                }
                                scrollBy(direction * cellPx * 4f * seconds)
                                updateDrag()
                            }
                        }
                    }
                    try {
                        while (true) {
                            // 长按成立后在子标签点击和滚动处理前消费，包括抬手，避免重复提交。
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == start.id } ?: break
                            if (change.isConsumed) break
                            fingerX = change.position.x
                            updateDrag()
                            change.consume()
                            if (!change.pressed) {
                                if (last != latestIndex) latestSelect(last)
                                break
                            }
                        }
                    } finally {
                        autoScroll.cancel()
                        dragPos = null
                    }
                }
            }
        } else Modifier
        Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface)
            .then(drag).horizontalScroll(scroll, enabled = !fits)) {
            Box(Modifier.offset(x = indicatorX, y = 4.dp).size(cell - 8.dp, 40.dp)
                .clip(RoundedCornerShape(14.dp)).background(indicator.copy(alpha = 0.12f)))
            Row {
                labels.forEachIndexed { i, label ->
                    val active = i == index
                    val lit = i == shown
                    val color by animateColorAsState(
                        if (lit) textTint(i) else MaterialTheme.colorScheme.onSurfaceVariant, tween(200), label = "标签颜色"
                    )
                    Box(
                        Modifier.width(cell).height(48.dp).selectable(selected = active, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, role = Role.Tab) { select(i) }
                            .semantics(mergeDescendants = true) { contentDescription = label },
                        contentAlignment = Alignment.Center
                    ) { Text(label, style = labelStyle, color = color, maxLines = 1) }
                }
            }
        }
    }
}

@Composable fun Segments(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    CapsuleTabs(labels, selected, select, padding = PaddingValues(0.dp))
}

/** 线路行：徽章 + 开往方向 + 起点终点 + 右侧到站，行间由调用方补发丝线。 */
@Composable fun LineRow(line: LineSummary, arrival: Arrival? = null, extraArrivals: List<Arrival> = emptyList(), onClick: () -> Unit) {
    val label = stringResource(R.string.to, line.to)
    Row(
        Modifier.fillMaxWidth().touch(line.name + label).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LineBadge(line.name)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (line.from.isNotBlank() && line.from != line.to) {
                Text(
                    stringResource(R.string.endpoints, line.from, line.to),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (arrival != null) {
            Spacer(Modifier.width(12.dp))
            Column(Modifier.widthIn(min = 76.dp, max = 96.dp), horizontalAlignment = Alignment.End) {
                ArrivalText(arrival)
                extraArrivals.take(1).forEach { ArrivalText(it) }
            }
        }
    }
}

/** 失败只延后下一轮，不关闭轮询；后台暂停，0 = 仅手动。 */
@Composable fun PollEvery20Seconds(enabled: Boolean = true, refresh: suspend () -> Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by rememberUpdatedState(refresh)
    val seconds = com.yll682.houche.data.RefreshPolicy.seconds
    val backoff = remember(seconds) { com.yll682.houche.data.RefreshBackoff(seconds) }
    LaunchedEffect(lifecycle, enabled, seconds) {
        if (enabled && seconds != 0) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val succeeded = current()
                delay(backoff.nextMillis(!succeeded))
            }
        }
    }
}

/**
 * 加载/出错提示项。[hasContent] = 当前已经有内容可看：
 * 后台刷新时不再插骨架屏（会把已有内容往下挤、造成闪动），刷新失败也不插错误卡片；
 * 只有首次加载（还没有内容）才显示骨架屏，只有没有内容时出错才显示错误卡片。
 */
fun LazyListScope.feedback(state: UiState<*>, cards: Int = 3, hasContent: Boolean = false, retry: () -> Unit) {
    if (!hasContent && (state is UiState.Loading || state is UiState.Error)) item { StateFeedback(state, cards, retry) }
}

@Composable fun HeaderSearchField(
    value: String, change: (String) -> Unit, hint: String, clear: () -> Unit,
    modifier: Modifier = Modifier, keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default, loading: Boolean = false
) {
    Box(modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Surface(shape = FieldShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().height(40.dp)) {}
        Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            BasicTextField(value, change, Modifier.weight(1f).height(48.dp).wrapContentHeight()
                .semantics { contentDescription = hint }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
                decorationBox = { field ->
                    Box { if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant); field() }
                })
            TelegramClearButton(value.isNotEmpty() || loading, loading, clear)
        }
    }
}
