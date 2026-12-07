package com.yll682.houche

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.core.City
import com.yll682.houche.ui.theme.HoucheTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class HoucheHostShellLifecycleTest {
    @get:Rule val compose = createComposeRule()

    private val app: HoucheApp get() = ApplicationProvider.getApplicationContext()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    @After fun tearDown() {
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
        runBlocking {
            app.graph.autoCity.pendingNotice.value?.let { app.graph.autoCity.undo(it) }
        }
    }

    @Test fun pendingNoticeWaitsForResumedLifecycleBeforeShowingBulletin() {
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        compose.setContent {
            HoucheTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    HoucheHostShell(app.graph) {
                        Box(Modifier.fillMaxSize()) {
                            Text("宿主页面")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val target = runBlocking {
            val current = app.graph.cities.defaultCity(app.graph.prefs.currentCityKey.first())
            val next = app.graph.cities.all().first { it.key != current.key }
            val check = checkNotNull(app.graph.autoCity.begin(current))
            assertTrue(app.graph.autoCity.apply(check, next))
            val suggestion = checkNotNull(app.graph.autoCity.pendingSuggestion.value)
            assertTrue(app.graph.autoCity.accept(suggestion))
            next
        }
        compose.waitForIdle()
        assertTrue(
            "仅 STARTED 时 repeatOnLifecycle(RESUMED) 不应弹出横幅，避免多页面重复弹窗",
            compose.onAllNodesWithText("撤销").fetchSemanticsNodes().isEmpty()
        )

        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("撤销").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("撤销").assertIsDisplayed()
        compose.onNodeWithText("已切换到${target.name}").assertIsDisplayed()
    }
}
