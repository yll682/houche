package com.yll682.houche.ui.components

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

/** 同步推进 Compose 延时与 Android 单调时钟，验证真实横幅只消耗 RESUMED 时间。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp", application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class BulletinLifecycleTest {
    @get:Rule val compose = createComposeRule()
    private val center = BulletinCenter()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private var committed = 0
    private val message = "已自动切换到泉州市"

    @After fun clear() {
        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            center.dismiss()
        }
    }

    @Test fun `已显示横幅在后台超过五秒仍保留且回前台仅继续剩余时间`() {
        show(Lifecycle.State.RESUMED)
        compose.onNodeWithText(message).assertIsDisplayed()
        val notice = compose.runOnIdle { checkNotNull(center.current) }
        advanceTime(2_000)

        changeState(Lifecycle.State.CREATED)
        advanceTime(8_000)
        compose.runOnIdle {
            assertSame("后台不能自动提交已显示的通知", notice, center.current)
            assertEquals(0, committed)
        }

        changeState(Lifecycle.State.RESUMED)
        advanceTime(2_000)
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.runOnIdle {
            assertSame("恢复前台后尚未耗尽剩余三秒", notice, center.current)
            assertEquals(0, committed)
        }
        advanceTime(1_100)
        compose.runOnIdle {
            assertNull("累计前台超过五秒即消失，恢复时不能重置为另一个五秒", center.current)
            assertEquals(1, committed)
        }
    }

    @Test fun `只有STARTED时不消耗通知时间首次RESUMED后才开始五秒倒计时`() {
        show(Lifecycle.State.STARTED)
        val notice = compose.runOnIdle { checkNotNull(center.current) }

        advanceTime(8_000)
        compose.runOnIdle {
            assertSame(notice, center.current)
            assertEquals(0, committed)
        }
        changeState(Lifecycle.State.RESUMED)
        advanceTime(4_000)
        compose.runOnIdle {
            assertSame("前台未满五秒时仍有撤销机会", notice, center.current)
            assertEquals(0, committed)
        }
        advanceTime(1_100)
        compose.runOnIdle {
            assertNull(center.current)
            assertEquals(1, committed)
        }
    }

    private fun show(state: Lifecycle.State) {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            owner.lifecycle.currentState = state
            center.show(message, commit = { committed++ })
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalAccessibilityManager provides null
            ) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) { BulletinHost(center) }
                }
            }
        }
        advanceTime(64)
    }

    private fun changeState(state: Lifecycle.State) {
        compose.runOnUiThread { owner.lifecycle.currentState = state }
        compose.waitForIdle()
    }

    private fun advanceTime(millis: Long) {
        val target = SystemClock.elapsedRealtime() + millis
        compose.mainClock.advanceTimeBy(millis)
        // Compose 的测试时钟负责 delay；Robolectric 时钟负责横幅暂停时扣减已用时间。
        val remaining = target - SystemClock.elapsedRealtime()
        if (remaining > 0) shadowOf(Looper.getMainLooper()).idleFor(remaining, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }
}
