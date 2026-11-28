package com.yll682.houche.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.AccessibilityManager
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** 将单调时钟注入为 Compose 测试时钟，验证横幅时长与前后台暂停。 */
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
        advanceTime(1_000)

        changeState(Lifecycle.State.CREATED)
        advanceTime(8_000)
        compose.runOnIdle {
            assertSame("后台不能自动提交已显示的通知", notice, center.current)
            assertEquals(0, committed)
        }

        changeState(Lifecycle.State.RESUMED)
        advanceTime(1_000)
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.runOnIdle {
            assertSame("恢复前台后尚未耗尽剩余两秒", notice, center.current)
            assertEquals(0, committed)
        }
        advanceTime(1_100)
        compose.runOnIdle {
            assertNull("累计前台超过三秒即消失，恢复时不能重置为另一个三秒", center.current)
            assertEquals(1, committed)
        }
    }

    @Test fun `只有STARTED时不消耗通知时间首次RESUMED后才开始三秒倒计时`() {
        show(Lifecycle.State.STARTED)
        val notice = compose.runOnIdle { checkNotNull(center.current) }

        advanceTime(8_000)
        compose.runOnIdle {
            assertSame(notice, center.current)
            assertEquals(0, committed)
        }
        changeState(Lifecycle.State.RESUMED)
        advanceTime(2_000)
        compose.runOnIdle {
            assertSame("前台未满三秒时仍有撤销机会", notice, center.current)
            assertEquals(0, committed)
        }
        advanceTime(1_100)
        compose.runOnIdle {
            assertNull(center.current)
            assertEquals(1, committed)
        }
    }

    @Test fun `普通横幅在三秒附近结束且只提交一次`() {
        show(Lifecycle.State.RESUMED)
        advanceTime(2_850)
        compose.runOnIdle {
            assertNotNull("约 2.9 秒仍保留撤销机会", center.current)
            assertEquals(0, committed)
        }
        advanceTime(200)
        compose.runOnIdle {
            assertNull("约 3.1 秒时结束而非继续停留五秒", center.current)
            assertEquals(1, committed)
        }
        advanceTime(5_000)
        compose.runOnIdle { assertEquals(1, committed) }
    }

    @Test fun `无障碍建议四秒时按建议延长`() {
        show(Lifecycle.State.RESUMED, recommendedTimeout(4_000))
        advanceTime(3_500)
        compose.runOnIdle { assertNotNull(center.current) }
        advanceTime(600)
        compose.runOnIdle {
            assertNull(center.current)
            assertEquals(1, committed)
        }
    }

    @Test fun `无障碍超长建议最多保留四点五秒`() {
        show(Lifecycle.State.RESUMED, recommendedTimeout(Long.MAX_VALUE))
        advanceTime(4_250)
        compose.runOnIdle { assertNotNull(center.current) }
        advanceTime(300)
        compose.runOnIdle {
            assertNull(center.current)
            assertEquals(1, committed)
        }
    }

    private fun recommendedTimeout(millis: Long) = object : AccessibilityManager {
        override fun calculateRecommendedTimeoutMillis(
            originalTimeoutMillis: Long,
            containsIcons: Boolean,
            containsText: Boolean,
            containsControls: Boolean
        ): Long {
            assertEquals(3_000L, originalTimeoutMillis)
            assertFalse(containsIcons)
            assertTrue(containsText)
            assertTrue(containsControls)
            return millis
        }
    }

    private fun show(state: Lifecycle.State, accessibility: AccessibilityManager? = null) {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            owner.lifecycle.currentState = state
            center.show(message, commit = { committed++ })
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalAccessibilityManager provides accessibility
            ) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        BulletinHost(center, elapsedRealtime = { compose.mainClock.currentTime })
                    }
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
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }
}
