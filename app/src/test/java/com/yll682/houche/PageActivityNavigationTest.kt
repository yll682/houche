package com.yll682.houche

import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.core.BusRepository
import com.yll682.houche.core.City
import com.yll682.houche.core.LineSummary
import com.yll682.houche.core.Route
import com.yll682.houche.core.RouteStation
import com.yll682.houche.core.Station
import com.yll682.houche.core.XmbusClient
import com.yll682.houche.core.ZsgjClient
import com.yll682.houche.ui.HomeTab
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class PageActivityNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app: HoucheApp get() = ApplicationProvider.getApplicationContext()
    private val city = City("11", "厦门市", "0592", "福建", "xiamen")
    private val station = Station("吕厝", "SM000170", lines = listOf(LineSummary("91路", "2", "第一码头", "软件园")))
    private val route = Route(
        name = "91路",
        id = "line-91",
        direction = "2",
        from = "第一码头",
        to = "软件园",
        stations = listOf(RouteStation("第一码头", 1), RouteStation("吕厝", 8), RouteStation("软件园", 20))
    )

    @Test fun pageActivityDoesNotInterceptBackByDefaultAndIsNotTranslucent() {
        val intent = PageActivity.createIntent(app, Screen.Stop(city, station))
        ActivityScenario.launch<PageActivity>(intent).use { scenario ->
            compose.waitUntil(10_000) { compose.onAllNodesWithText("吕厝").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            scenario.onActivity { activity ->
                val attrs = activity.obtainStyledAttributes(intArrayOf(android.R.attr.windowIsTranslucent))
                val translucent = attrs.getBoolean(0, false)
                attrs.recycle()
                assertFalse("PageActivity 不得设为半透明，否则系统无法走原生跨 Activity 动效", translucent)
                assertFalse(
                    "平时不得启用 BackHandler 拦截系统返回",
                    activity.onBackPressedDispatcher.hasEnabledCallbacks()
                )
            }
        }
    }

    @Test fun pageActivityInterceptsBackOnlyWhileSheetIsOpenAndTopBackFinishesActivity() {
        val intent = PageActivity.createIntent(app, Screen.Vehicle(city, route, "闽D28810", RouteStation("吕厝", 8)))
        ActivityScenario.launch<PageActivity>(intent).use { scenario ->
            compose.waitUntil(10_000) { compose.onAllNodesWithText("闽D28810").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            scenario.onActivity { activity ->
                assertFalse("未打开弹窗时不应拦截返回键", activity.onBackPressedDispatcher.hasEnabledCallbacks())
            }

            compose.onNodeWithText("下车提醒站").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("sheet-panel").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            scenario.onActivity { activity ->
                assertTrue("SheetHostLayer 打开弹窗时应启用 BackHandler", activity.onBackPressedDispatcher.hasEnabledCallbacks())
                activity.onBackPressedDispatcher.onBackPressed()
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("sheet-panel").fetchSemanticsNodes().isEmpty() }
            compose.waitForIdle()
            scenario.onActivity { activity ->
                assertFalse("返回键应先关闭弹窗而不关闭页面", activity.isFinishing)
                assertFalse("弹窗关闭后必须恢复不拦截返回键", activity.onBackPressedDispatcher.hasEnabledCallbacks())
            }

            compose.onNodeWithContentDescription("返回").performClick()
            compose.waitForIdle()
            scenario.onActivity { activity ->
                assertTrue("顶栏返回按钮应 finish 当前 PageActivity", activity.isFinishing)
            }
        }
    }

    @Test fun pageActivitySearchMetroTransferStartsSingleTaskMainActivity() {
        val pendingField = AppGraph::class.java.getDeclaredField("pending").apply { isAccessible = true }
        val previousPending = pendingField.get(app.graph)
        val mockHttp = HttpClient(MockEngine) {
            engine {
                addHandler {
                    respond(
                        content = """{"success":true,"code":0,"data":[]}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json")
                    )
                }
            }
        }
        val mockRepo = BusRepository(XmbusClient("search-test", mockHttp), ZsgjClient(mockHttp))
        pendingField.set(app.graph, CompletableDeferred(mockRepo))
        try {
            val intent = PageActivity.createIntent(app, Screen.Search(city))
            ActivityScenario.launch<PageActivity>(intent).use { scenario ->
                compose.waitUntil(10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(hasSetTextAction()).performTextInput("地铁一号线")
                val metroRow = hasText("地铁一号线") and hasClickAction() and !hasSetTextAction()
                compose.waitUntil(10_000) { compose.onAllNodes(metroRow).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(metroRow).performClick()
                compose.waitForIdle()

                scenario.onActivity { activity ->
                    val launched = shadowOf(activity).nextStartedActivity
                    assertNotNull("点击搜索结果中的地铁应启动 MainActivity", launched)
                    assertEquals(MainActivity::class.java.name, launched.component?.className)
                    assertEquals("1", launched.getStringExtra(MainActivity.EXTRA_METRO_LINE))
                    assertNotNull(launched.getStringExtra(MainActivity.EXTRA_METRO_CITY))
                    assertNotEquals(0, launched.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    assertNotEquals(0, launched.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            }
        } finally {
            pendingField.set(app.graph, previousPending)
            mockHttp.close()
        }
    }

    @Test fun pageActivityMountsBulletinHostAndDisplaysCitySwitchNotice() {
        val intent = PageActivity.createIntent(app, Screen.Stop(city, station))
        try {
            ActivityScenario.launch<PageActivity>(intent).use {
                compose.waitUntil(10_000) { compose.onAllNodesWithText("吕厝").fetchSemanticsNodes().isNotEmpty() }
                compose.waitForIdle()

                val target = kotlinx.coroutines.runBlocking {
                    val current = app.graph.cities.defaultCity(app.graph.prefs.currentCityKey.first())
                    val next = app.graph.cities.all().first { it.key != current.key }
                    val check = checkNotNull(app.graph.autoCity.begin(current))
                    assertTrue(app.graph.autoCity.apply(check, next))
                    val suggestion = checkNotNull(app.graph.autoCity.pendingSuggestion.value)
                    assertTrue(app.graph.autoCity.accept(suggestion))
                    next
                }
                compose.waitUntil(10_000) { compose.onAllNodesWithText("撤销").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("撤销").assertIsDisplayed()
                compose.onNodeWithText("已切换到${target.name}").assertIsDisplayed()
            }
        } finally {
            kotlinx.coroutines.runBlocking {
                app.graph.autoCity.pendingNotice.value?.let { app.graph.autoCity.undo(it) }
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = HoucheApp::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PageIntentAndMetroLaunchTest {
    private val app: HoucheApp get() = ApplicationProvider.getApplicationContext()
    private val city = City("11", "厦门市", "0592", "福建", "xiamen")
    private val station = Station("吕厝", "SM000170", lines = listOf(LineSummary("91路", "2", "第一码头", "软件园")))
    private val route = Route(
        name = "91路",
        id = "line-91",
        direction = "2",
        from = "第一码头",
        to = "软件园",
        stations = listOf(RouteStation("第一码头", 1), RouteStation("吕厝", 8), RouteStation("软件园", 20))
    )

    @Test fun intentRoundTripsAllFivePageScreensWithoutAppGraphCache() {
        val screens = listOf(
            Screen.Search(city),
            Screen.Line(city, LineSummary("91路", "2", "第一码头", "软件园"), station),
            Screen.Stop(city, station),
            Screen.Times(city, route),
            Screen.Vehicle(city, route, "闽D28810", RouteStation("吕厝", 8))
        )
        screens.forEach { screen ->
            val intent = PageActivity.createIntent(app, screen)
            assertNull("正常体积参数不应占用缓存标识", intent.getStringExtra(PageActivity.EXTRA_SCREEN_KEY))
            assertEquals("模拟进程重建时仅靠 Intent 还原", screen, PageActivity.resolveScreen(intent, graph = null))
        }
    }

    @Test fun oversizedRouteUsesAppGraphCacheInProcessAndCompactFallbackAfterProcessDeath() {
        val hugePath = JsonArray(List(15_000) { JsonPrimitive("118.123456,24.456789") })
        val oversized = route.copy(path = hugePath)
        val screen = Screen.Vehicle(city, oversized, "闽D28810", RouteStation("吕厝", 8))

        val intent = PageActivity.createIntent(app, screen)
        assertNotNull("超大参数应写入 AppGraph 兜底标识", intent.getStringExtra(PageActivity.EXTRA_SCREEN_KEY))

        val inProcess = PageActivity.resolveScreen(intent, app.graph) as Screen.Vehicle
        assertEquals("进程内优先取回完整参数（含轨迹）", hugePath, inProcess.route.path)

        val afterProcessDeath = PageActivity.resolveScreen(intent, graph = null) as Screen.Vehicle
        assertEquals("进程重建兜底保留核心字段", oversized.id, afterProcessDeath.route.id)
        assertEquals(oversized.name, afterProcessDeath.route.name)
        assertEquals(oversized.stations, afterProcessDeath.route.stations)
        assertEquals("闽D28810", afterProcessDeath.plate)
        assertEquals(JsonNull, afterProcessDeath.route.path)
    }

    @Test fun appGraphRecentRoutesIsolateCitiesAndEvictLeastRecentlyUsed() {
        val graph = app.graph
        val otherCity = City("beijing", "北京市", "010", "北京", "beijing")
        for (index in 1..35) {
            graph.rememberRoute(city, route.copy(id = "r-$index", name = "${index}路"))
        }
        graph.rememberRoute(otherCity, route.copy(id = "bj-1", name = "1路"))

        val xiamenIds = graph.recentRoutesForCity(city.key).map { it.id }
        val beijingIds = graph.recentRoutesForCity(otherCity.key).map { it.id }
        assertTrue("总容量限制 32 条，最老线路应被淘汰", xiamenIds.size <= 32)
        assertFalse("最早期线路 r-1 应已淘汰", "r-1" in xiamenIds)
        assertTrue("最新线路应保留", "r-35" in xiamenIds)
        assertEquals(listOf("bj-1"), beijingIds)
    }

    @Test fun mainActivityOnNewIntentHandlesMetroExtrasAndSwitchesToMetroTab() {
        val otherCity = City("beijing", "北京市", "010", "北京", "beijing")
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).create()
        try {
            val activity = controller.get()
            val navigation = ViewModelProvider(activity)[NavigationState::class.java]
            navigation.segment = HomeTab.FAVORITES

            val incoming = MainActivity.createMetroIntent(app, "2", otherCity)
            controller.newIntent(incoming)

            assertEquals(HomeTab.METRO, navigation.segment)
            assertEquals("2", navigation.pendingMetroLine)
            assertEquals(otherCity, navigation.metroCity)
            assertFalse(incoming.hasExtra(MainActivity.EXTRA_METRO_LINE))
            assertFalse(incoming.hasExtra(MainActivity.EXTRA_METRO_CITY))
        } finally {
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
