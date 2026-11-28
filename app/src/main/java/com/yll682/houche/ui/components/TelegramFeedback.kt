package com.yll682.houche.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yll682.houche.R
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*

/** Each operation has exactly one terminal state, including replacement and navigation detach. */
class UndoBulletin(val id:Long,val message:String,private val restore:()->Unit,private val finalize:()->Unit={}) {
    private val finished=AtomicBoolean(false)
    fun undo() { if(finished.compareAndSet(false,true)) restore() }
    fun commit() { if(finished.compareAndSet(false,true)) finalize() }
}
@Stable class BulletinCenter {
    var current by mutableStateOf<UndoBulletin?>(null);private set
    private var nextId=0L
    fun show(message:String,undo:()->Unit={},commit:()->Unit={}) { current?.commit();current=UndoBulletin(++nextId,message,undo,commit) }
    fun undo(id:Long) { current?.takeIf { it.id==id }?.let { it.undo();current=null } }
    fun dismiss() { current?.commit();current=null }
}
val LocalBulletinCenter=staticCompositionLocalOf { BulletinCenter() }

/** 横幅只累计前台时间，退场期间保留同一份内容与按钮样式。 */
@Composable fun BulletinHost(
    center: BulletinCenter,
    modifier: Modifier = Modifier,
    elapsedRealtime: () -> Long = { android.os.SystemClock.elapsedRealtime() }
) {
    val current=center.current
    var displayed by remember { mutableStateOf(current) }
    var exitDirection by remember { mutableIntStateOf(0) }
    SideEffect {
        if (current != null) {
            displayed = current
            exitDirection = 0
        }
    }
    val accessibility=LocalAccessibilityManager.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock by rememberUpdatedState(elapsedRealtime)
    LaunchedEffect(current?.id, lifecycle) {
        if(current!=null) {
            var remaining = (accessibility?.calculateRecommendedTimeoutMillis(
                3000L, containsText = true, containsIcons = false, containsControls = true
            ) ?: 3000L).coerceIn(3000L, 4500L)
            // 撤销时间只累计前台可见时间，切到后台不能消耗掉用户的操作机会。
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val started = clock()
                try { delay(remaining); if(center.current?.id==current.id)center.dismiss() }
                finally { remaining = (remaining - (clock() - started)).coerceAtLeast(0L) }
            }
        }
    }
    AnimatedVisibility(
        current != null,
        modifier = modifier,
        enter = slideInVertically(tween(220, easing = TelegramDecelerate)) { it },
        exit = if (exitDirection == 0) {
            slideOutVertically(tween(200, easing = TelegramDecelerate)) { it }
        } else {
            slideOutHorizontally(tween(200, easing = TelegramDecelerate)) { it * exitDirection }
        }
    ) {
        val item = displayed ?: return@AnimatedVisibility
        key(item.id) {
            BulletinCard(item, center) { direction ->
                // 旧横幅退场或被替换后，任何迟到的手势都不能关掉新横幅。
                if (center.current?.id == item.id) {
                    exitDirection = direction
                    center.dismiss()
                    true
                } else false
            }
        }
    }
}

@Composable private fun BulletinCard(item: UndoBulletin, center: BulletinCenter, onDismiss: (Int) -> Boolean) {
    var width by remember { mutableFloatStateOf(0f) }
    val offset = remember { Animatable(0f) }
    var fingerOffset by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val latestDismiss by rememberUpdatedState(onDismiss)
    val closeLabel = stringResource(R.string.close)
    Surface(
        modifier = Modifier
            .onSizeChanged { width = it.width.toFloat() }
            .semantics { dismiss(closeLabel) { latestDismiss(0) } }
            .pointerInput(item.id) {
                val input = this
                coroutineScope {
                    val gestures = this
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (center.current?.id != item.id) return@awaitEachGesture
                        val initialOffset = if (dragging) fingerOffset else offset.value
                        val velocity = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                        fun move(change: PointerInputChange) {
                            fingerOffset = (initialOffset + change.position.x - down.position.x).coerceIn(-width, width)
                            velocity.addPosition(change.uptimeMillis, change.position)
                            change.consume()
                        }
                        var verticalFirst = false
                        // 在 Main 阶段的横向 slop 之前锁定首次越界方向，不消费垂直事件。
                        val directionGuard = gestures.launch(start = CoroutineStart.UNDISPATCHED) {
                            input.awaitPointerEventScope {
                                var activeId = down.id
                                var total = Offset.Zero
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == activeId } ?: break
                                    if (!change.pressed) {
                                        activeId = event.changes.firstOrNull { it.pressed }?.id ?: break
                                        continue
                                    }
                                    total += change.position - change.previousPosition
                                    if (max(abs(total.x), abs(total.y)) >= viewConfiguration.touchSlop) {
                                        verticalFirst = abs(total.y) >= abs(total.x)
                                        break
                                    }
                                }
                            }
                        }
                        try {
                            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                if (!verticalFirst) {
                                    dragging = true
                                    scope.launch { offset.stop() }
                                    move(change)
                                }
                            }
                            if (start != null) {
                                val released = horizontalDrag(start.id) { move(it) }
                                currentEvent.changes.firstOrNull { it.id == start.id }?.let {
                                    velocity.addPosition(it.uptimeMillis, it.position)
                                }
                                val speed = velocity.calculateVelocity().x
                                val shouldDismiss = released && (
                                    swipeArmed(fingerOffset, width) ||
                                        (abs(fingerOffset) > viewConfiguration.touchSlop &&
                                            abs(speed) > 3500f && fingerOffset * speed > 0f)
                                    )
                                scope.launch {
                                    // 先接住手指的最终位置，避免切换到动画值时闪回原点。
                                    offset.snapTo(fingerOffset)
                                    dragging = false
                                    if (shouldDismiss) latestDismiss(if (fingerOffset < 0f) -1 else 1)
                                    else offset.animateTo(0f, tween(200, easing = TelegramDecelerate))
                                }
                            }
                        } finally {
                            directionGuard.cancel()
                        }
                    }
                }
            }
            // 手势坐标系留在固定外层，只有横幅的绘制内容随手指平移。
            .graphicsLayer { translationX = if (dragging) fingerOffset else offset.value },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        shadowElevation = 3.dp
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(item.message, Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.inverseOnSurface)
            TextButton({ center.undo(item.id) }) {
                Text(stringResource(R.string.undo), color = MaterialTheme.colorScheme.inversePrimary)
            }
        }
    }
}

internal fun swipeArmed(offset:Float,width:Float)=width>0f && abs(offset)>=width*.45f

/** M19: direction slop arbitration is owned by detectHorizontalDragGestures; vertical scrolling wins.
 * Cross-threshold haptic, 300ms radial reveal and 170ms glyph bounce use separate channels.
 */
@Composable fun SwipeHistoryRow(key:String,onDelete:()->Unit,modifier:Modifier=Modifier,content:@Composable ()->Unit) {
    var width by remember(key) { mutableFloatStateOf(1f) }
    val offset=remember(key) { Animatable(0f) }
    var fingerOffset by remember(key) { mutableFloatStateOf(0f) }
    var dragging by remember(key) { mutableStateOf(false) }
    var armed by remember(key) { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val haptic=LocalHapticFeedback.current
    val latestDelete=rememberUpdatedState(onDelete)
    val reveal by animateFloatAsState(if(armed)1f else 0f,tween(300,easing=FastOutLinearInEasing),label="swipe-reveal")
    val bounce by animateFloatAsState(if(armed)1f else 0f,tween(170,easing=Easing { android.view.animation.OvershootInterpolator(1.5f).getInterpolation(it) }),label="swipe-glyph")
    val x=if(dragging)fingerOffset else offset.value
    val error=MaterialTheme.colorScheme.error
    Box(modifier.onSizeChanged { width=it.width.toFloat() }.clipToBounds()
        .semantics { customActions = listOf(CustomAccessibilityAction("删除搜索记录") { latestDelete.value(); true }) }
        .pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val velocity = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
            fun move(change: PointerInputChange) {
                fingerOffset = (change.position.x - down.position.x).coerceIn(-width, 0f)
                velocity.addPosition(change.uptimeMillis, change.position)
                val next = swipeArmed(fingerOffset, width)
                if (next != armed) { armed = next; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                change.consume()
            }
            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                if (change.position.x < down.position.x) {
                    dragging = true; scope.launch { offset.stop() }; move(change)
                }
            }
            if (start != null) {
                val released = horizontalDrag(start.id) { move(it) }
                val speed = velocity.calculateVelocity().x
                val commit = released && (swipeArmed(fingerOffset, width) || (fingerOffset < -viewConfiguration.touchSlop && speed < -3500f))
                dragging = false
                if (commit) {
                    latestDelete.value()
                    scope.launch { offset.snapTo(fingerOffset); offset.animateTo(-width, tween(180, easing = TelegramDecelerate)) }
                } else {
                    armed = false
                    scope.launch { offset.snapTo(fingerOffset); offset.animateTo(0f, tween(200, easing = TelegramDecelerate)) }
                }
            }
        }
    }) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(error.copy(alpha=.65f))
            drawCircle(error,radius=size.maxDimension*reveal,center=Offset(size.width-28.dp.toPx(),size.height/2))
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end=16.dp).graphicsLayer { scaleX=.85f+.15f*bounce;scaleY=scaleX }) {
            Icon(Icons.Outlined.DeleteOutline,null,tint=Color.White)
        }
        Box(Modifier.offset { IntOffset(x.roundToInt(),0) }) { content() }
    }
}
