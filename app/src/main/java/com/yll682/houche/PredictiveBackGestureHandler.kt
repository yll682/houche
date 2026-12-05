package com.yll682.houche

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** activity-compose 1.9.3 的 Flow 不包含 start，补上它才能按真实按下位置计算 X/Y。 */
@Composable
internal fun PredictiveBackGestureHandler(enabled: Boolean, onBack: suspend (Flow<BackEventCompat>) -> Unit) {
    val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val currentOnBack by rememberUpdatedState(onBack)
    val callback = remember {
        StartAwareBackCallback(enabled, scope) { events -> currentOnBack(events) }
    }
    SideEffect {
        if (!enabled && callback.isEnabled) callback.cancelGesture()
        callback.isEnabled = enabled
    }
    DisposableEffect(dispatcher, lifecycleOwner) {
        dispatcher.addCallback(lifecycleOwner, callback)
        onDispose { callback.cancelGesture(); callback.remove() }
    }
}

private class StartAwareBackCallback(
    enabled: Boolean,
    private val scope: CoroutineScope,
    private val onBack: suspend (Flow<BackEventCompat>) -> Unit
) : OnBackPressedCallback(enabled) {
    private var events: Channel<BackEventCompat>? = null
    private var gestureJob: Job? = null
    private var predictive = false

    private fun begin(start: BackEventCompat?) {
        // 与官方处理器相同：新手势会取消旧手势协程，已提交退场由调用方的独立作用域保障。
        cancelGesture()
        val channel = Channel<BackEventCompat>(Channel.BUFFERED)
        events = channel
        predictive = start != null
        start?.let { channel.trySend(it) }
        gestureJob = scope.launch { onBack(channel.receiveAsFlow()) }
    }

    fun cancelGesture() {
        events?.cancel()
        gestureJob?.cancel()
        events = null
        gestureJob = null
        predictive = false
    }

    override fun handleOnBackStarted(backEvent: BackEventCompat) { begin(backEvent) }
    override fun handleOnBackProgressed(backEvent: BackEventCompat) { events?.trySend(backEvent) }
    override fun handleOnBackPressed() {
        if (!predictive) begin(null)
        events?.close()
        predictive = false
    }
    override fun handleOnBackCancelled() { cancelGesture() }
}
