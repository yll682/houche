package com.yll682.houche.ui.screens.home

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.AppGraph
import com.yll682.houche.R
import com.yll682.houche.core.City
import com.yll682.houche.data.CitySuggestion
import com.yll682.houche.data.Position
import com.yll682.houche.data.Prefs
import com.yll682.houche.ui.HomeTab
import com.yll682.houche.ui.UiState
import com.yll682.houche.ui.screens.settings.SettingsViewModel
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

/** 真实首页排版与点击；集成用例连接进程级判城控制器和 DataStore。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi", application = Application::class)
class HomeCitySuggestionUiTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val store = ViewModelStore()
    private val xiamen = City("11", "厦门市", code = "0592")
    private val quanzhou = City("quanzhou", "泉州市")
    private val position = Position(24.8741, 118.5977, accuracy = 20f)
    private val proposal get() = CitySuggestion(1L, xiamen.key, xiamen, quanzhou)
    private fun prompt(city: City = quanzhou) = "检测到你在${city.name}，要切过去吗？"

    @After fun clear() { compose.runOnUiThread { store.clear() } }

    @Test fun suggestionAppearsBelowLocationStatusWithBothActions() {
        compose.setContent { Content(suggestion = proposal) }

        val status = compose.onNodeWithText(app.getString(R.string.location_fallback)).assertIsDisplayed()
        val suggestion = compose.onNodeWithText(prompt()).assertIsDisplayed()
        compose.onNodeWithText("切换").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("忽略").assertIsDisplayed().assertHasClickAction()
        assertTrue(
            "建议放在附近站点状态行下方",
            suggestion.fetchSemanticsNode().boundsInRoot.top >= status.fetchSemanticsNode().boundsInRoot.bottom
        )
    }

    @Test fun switchCallsAcceptWithTheDisplayedSuggestion() {
        val suggestion = proposal
        var accepted: CitySuggestion? = null
        var ignored = 0
        compose.setContent {
            Content(suggestion = suggestion, accept = { accepted = it }, ignore = { ignored++ })
        }

        compose.onNodeWithText("切换").performClick()

        compose.runOnIdle {
            assertSame(suggestion, accepted)
            assertEquals(0, ignored)
        }
    }

    @Test fun ignoreCallsIgnoreWithTheDisplayedSuggestion() {
        val suggestion = proposal
        var ignored: CitySuggestion? = null
        var accepted = 0
        compose.setContent {
            Content(suggestion = suggestion, accept = { accepted++ }, ignore = { ignored = it })
        }

        compose.onNodeWithText("忽略").performClick()

        compose.runOnIdle {
            assertSame(suggestion, ignored)
            assertEquals(0, accepted)
        }
    }

    @Test fun sameCityKeyAndSuggestionForAnOldPageStayHidden() {
        var suggestion: CitySuggestion? by mutableStateOf(
            CitySuggestion(1L, xiamen.key, xiamen, xiamen.copy(name = "同一城市的别名"))
        )
        compose.setContent { Content(suggestion = suggestion) }
        assertNoSuggestion()

        compose.runOnIdle { suggestion = CitySuggestion(2L, quanzhou.key, quanzhou, City("zhangzhou", "漳州市")) }
        assertNoSuggestion()

        compose.runOnIdle { suggestion = proposal }
        compose.onNodeWithText(prompt()).assertIsDisplayed()
    }

    @Test fun suggestionOnlyAppearsOnBusAndReturnsWhenComingBack() {
        var segment by mutableIntStateOf(HomeTab.BUS)
        compose.setContent {
            Content(suggestion = proposal, segment = segment, selectSegment = { segment = it })
        }
        compose.onNodeWithText(prompt()).assertIsDisplayed()

        listOf("地铁", "收藏", "设置").forEach { label ->
            compose.onNode(hasText(label) and hasClickAction()).performClick()
            assertNoSuggestion()
        }

        compose.onNode(hasText("公交") and hasClickAction()).performClick()
        compose.onNodeWithText(prompt()).assertIsDisplayed()
    }

    @Test fun missingOrRevokedPermissionHidesAnOtherwiseValidSuggestion() {
        var granted by mutableStateOf(false)
        var denied by mutableStateOf(false)
        compose.setContent { Content(suggestion = proposal, granted = granted, denied = denied) }
        assertNoSuggestion()

        compose.runOnIdle { granted = true }
        compose.onNodeWithText(prompt()).assertIsDisplayed()

        compose.runOnIdle { denied = true }
        assertNoSuggestion()
    }

    @Test fun absentOrClearedSuggestionLeavesNoPromptOrActions() {
        var suggestion: CitySuggestion? by mutableStateOf(null)
        compose.setContent { Content(suggestion = suggestion) }
        assertNoSuggestion()

        compose.runOnIdle { suggestion = proposal }
        compose.onNodeWithText(prompt()).assertIsDisplayed()

        compose.runOnIdle { suggestion = null }
        assertNoSuggestion()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h640dp-mdpi")
    fun narrowScreenKeepsBothActionsVisibleAndTouchableWithLongCityName() {
        val city = City("long-name", "克孜勒苏柯尔克孜自治州")
        val suggestion = CitySuggestion(1L, xiamen.key, xiamen, city)
        var accepted = 0
        var ignored = 0
        compose.setContent {
            Content(suggestion = suggestion, accept = { accepted++ }, ignore = { ignored++ })
        }

        val text = compose.onNodeWithText(prompt(city)).assertIsDisplayed()
        val switch = compose.onNodeWithText("切换").assertIsDisplayed()
        val ignore = compose.onNodeWithText("忽略").assertIsDisplayed()
        val switchBounds = switch.fetchSemanticsNode().boundsInRoot
        val ignoreBounds = ignore.fetchSemanticsNode().boundsInRoot
        val rootBounds = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("建议文案为右侧操作让出空间", text.fetchSemanticsNode().boundsInRoot.right <= switchBounds.left)
        assertTrue("两个点击区域不能重叠", switchBounds.right <= ignoreBounds.left)
        assertTrue("忽略操作不能超出窄屏", ignoreBounds.right <= rootBounds.right)
        listOf(switch, ignore).forEach { action ->
            val layouts = mutableListOf<TextLayoutResult>()
            action.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val diagnostic = "文字=${layout.layoutInput.text}，size=${layout.size}，" +
                "constraints=${layout.layoutInput.constraints}，" +
                "宽溢出=${layout.didOverflowWidth}，高溢出=${layout.didOverflowHeight}，" +
                "段落=${layout.multiParagraph.width}x${layout.multiParagraph.height}，" +
                "行=" + (0 until layout.lineCount).joinToString { line ->
                    "${layout.getLineLeft(line)},${layout.getLineTop(line)}," +
                        "${layout.getLineRight(line)},${layout.getLineBottom(line)}，" +
                        "baseline=${layout.getLineBaseline(line)}，省略=${layout.isLineEllipsized(line)}"
                }
            println("窄屏建议操作：$diagnostic")
            assertEquals(diagnostic, 1, layout.lineCount)
            assertFalse("操作文字不能裁切：$diagnostic", layout.hasVisualOverflow)
        }
        switch.performTouchInput { click() }
        ignore.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, accepted)
            assertEquals(1, ignored)
        }
    }

    @Test fun homeScreenObservesSuggestionAndOnlySwitchClickWritesTheCity() {
        val graph = graphScreen()
        assertNoSuggestion()

        resolveQuanzhou(graph)

        compose.onNodeWithText(prompt()).assertIsDisplayed()
        assertEquals("判城只产生建议", xiamen.key, currentKey(graph))
        assertEquals(quanzhou, graph.locatedCity.value)
        compose.onNodeWithText("切换").performClick()
        compose.waitUntil(10_000) { graph.autoCity.pendingSuggestion.value == null }
        assertNoSuggestion()
        assertEquals("点击后由进程级入口写入偏好", quanzhou.key, currentKey(graph))
        assertEquals("新 Prefs 实例也能看到换城结果", quanzhou.key, runBlocking { Prefs(app).currentCityKey.first() })
    }

    @Test fun homeScreenIgnoreClearsSuggestionAndSuppressesTheSameCityWithoutSwitching() {
        val graph = graphScreen()
        resolveQuanzhou(graph)
        compose.onNodeWithText(prompt()).assertIsDisplayed()

        compose.onNodeWithText("忽略").performClick()
        compose.waitUntil(10_000) { graph.autoCity.pendingSuggestion.value == null }

        assertNoSuggestion()
        assertEquals(xiamen.key, currentKey(graph))
        resolveQuanzhou(graph)
        assertNoSuggestion()
        assertNull("忽略后同一城市不能立即再次建议", graph.autoCity.pendingSuggestion.value)
        assertEquals(xiamen.key, currentKey(graph))
        assertEquals("忽略不清掉实际定位城市", quanzhou, graph.locatedCity.value)
    }

    @Test fun failedResolutionClearsTheVisibleSuggestionWithoutChangingCity() {
        val graph = graphScreen()
        resolveQuanzhou(graph)
        compose.onNodeWithText(prompt()).assertIsDisplayed()

        runBlocking { graph.autoCity.apply(checkNotNull(graph.autoCity.begin(xiamen)), null) }

        assertNoSuggestion()
        assertEquals(xiamen.key, currentKey(graph))
    }

    @Test fun manualSelectionClearsTheRowAndOldOrFreshLocationCannotSwitchItBack() {
        val graph = graphScreen()
        resolveQuanzhou(graph)
        compose.onNodeWithText(prompt()).assertIsDisplayed()
        runBlocking {
            val inFlight = checkNotNull(graph.autoCity.begin(xiamen))
            graph.autoCity.select(quanzhou)
            assertFalse("手选前发出的旧定位票据失效", graph.autoCity.apply(inFlight, xiamen))
            val fresh = checkNotNull(graph.autoCity.begin(quanzhou))
            assertFalse("新首页的定位在手动抑制期内也不能产生建议", graph.autoCity.apply(fresh, xiamen))
        }

        assertNoSuggestion()
        assertNull(graph.autoCity.pendingSuggestion.value)
        assertEquals("手选泉州后保持泉州，绝不能被厦门定位顶回", quanzhou.key, currentKey(graph))
    }

    @Composable
    private fun Content(
        suggestion: CitySuggestion?,
        segment: Int = HomeTab.BUS,
        selectSegment: (Int) -> Unit = {},
        granted: Boolean = true,
        denied: Boolean = false,
        accept: (CitySuggestion) -> Unit = {},
        ignore: (CitySuggestion) -> Unit = {}
    ) {
        HoucheTheme {
            HomeContent(
                state = UiState.Success(HomeData(position = position, permissionDenied = denied)),
                city = xiamen,
                granted = granted,
                segment = segment,
                selectSegment = selectSegment,
                locate = {},
                search = {},
                cities = {},
                line = { _, _, _ -> },
                station = { _, _ -> },
                suggestion = suggestion,
                acceptSuggestion = accept,
                ignoreSuggestion = ignore
            )
        }
    }

    private fun graphScreen(): AppGraph {
        val graph = AppGraph(app)
        // 初始偏好直接写入，避免把测试准备误当成刚刚发生的手动选城。
        runBlocking { graph.prefs.setCurrentCity(xiamen.key) }
        lateinit var home: HomeViewModel
        lateinit var settings: SettingsViewModel
        compose.runOnUiThread {
            home = HomeViewModel(graph, xiamen).also { store.put("home", it) }
            settings = SettingsViewModel(graph, xiamen).also { store.put("settings", it) }
        }
        compose.setContent {
            HoucheTheme {
                HomeScreen(
                    vm = home,
                    settingsVm = settings,
                    granted = true,
                    segment = HomeTab.BUS,
                    selectSegment = {},
                    locate = {},
                    search = {},
                    cities = {},
                    line = { _, _, _ -> },
                    station = { _, _ -> }
                )
            }
        }
        return graph
    }

    private fun resolveQuanzhou(graph: AppGraph) = runBlocking {
        graph.autoCity.apply(checkNotNull(graph.autoCity.begin(xiamen)), quanzhou)
    }

    private fun currentKey(graph: AppGraph) = runBlocking { graph.prefs.currentCityKey.first() }

    private fun assertNoSuggestion() {
        compose.onNodeWithText("检测到你在", substring = true).assertDoesNotExist()
        compose.onNodeWithText("切换").assertDoesNotExist()
        compose.onNodeWithText("忽略").assertDoesNotExist()
    }
}
