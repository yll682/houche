package com.yll682.houche.ui.screens.home

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.AppGraph
import com.yll682.houche.RootViewModel
import com.yll682.houche.core.*
import com.yll682.houche.data.Position
import com.yll682.houche.ui.UiState
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 真实 Root、Home、偏好与城市资源；HTTP 和定位可控，不绕过判城或提交入口。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeCitySuggestionTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = ViewModelStore()
    private val clients = mutableListOf<HttpClient>()
    private lateinit var graph: AppGraph
    private lateinit var xiamen: City
    private lateinit var quanzhou: City
    private lateinit var zhangzhou: City
    private val quanzhouPosition = Position(24.8741, 118.5977, accuracy = 20f)
    private val xiamenPosition = Position(24.4798, 118.0894, accuracy = 20f)

    @Before fun prepare() = runBlocking {
        graph = AppGraph(app)
        val cities = graph.cities.all()
        xiamen = cities.single { it.name == "厦门市" }
        quanzhou = cities.single { it.name == "泉州市" }
        zhangzhou = cities.single { it.name == "漳州市" }
        // 初始化不是手选，不能提前开启三十分钟抑制。
        graph.prefs.setCurrentCity(xiamen.key)
    }

    @After fun clear() {
        store.clear()
        clients.forEach { it.close() }
    }

    @Test fun `人在泉州当前厦门只产生建议且旧首页继续厦门原生附近查询`() {
        val root = root()
        val server = Server()
        val home = home(xiamen, repository(server)) { quanzhouPosition }

        val job = home.locate(automatic = true)
        await { job.isCompleted && home.state.value.data!!.hasMetro }

        val suggestion = checkNotNull(graph.autoCity.pendingSuggestion.value)
        assertEquals(xiamen, suggestion.previous)
        assertEquals(quanzhou, suggestion.city)
        assertCity(root, xiamen)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertEquals(quanzhouPosition, home.state.value.data!!.position)
        assertFalse(home.state.value.data!!.cityResolved)
        assertTrue(home.state.value.data!!.stations.isEmpty())
        assertEquals(listOf(quanzhou.name), server.nearbyCities.toList())
        assertEquals(listOf("nearestExactStation"), server.nativePaths.toList())
        assertNull("判城不能产生已经换城的通知", graph.autoCity.pendingNotice.value)
        assertFalse(home.state.value is UiState.Error)
    }

    @Test fun `确认建议才刷新Root与泉州首页并复用三十秒坐标和原始106缓存`() {
        val root = root()
        val server = Server()
        val repo = repository(server)
        val locations = AtomicInteger()
        val locate: suspend () -> Position = { locations.incrementAndGet(); quanzhouPosition }
        val original = home(xiamen, repo, locate)
        val locating = original.locate(automatic = true)
        await { locating.isCompleted }
        assertCity(root, xiamen)

        val suggestion = checkNotNull(graph.autoCity.pendingSuggestion.value)
        val accept = graph.acceptCitySuggestion(suggestion)
        await { accept.isCompleted && root.state.value.data?.city == quanzhou }
        assertFalse(accept.isCancelled)
        assertCity(root, quanzhou)
        assertNull(graph.autoCity.pendingSuggestion.value)
        assertEquals(quanzhou, graph.locatedCity.value)

        val refreshed = home(checkNotNull(root.state.value.data!!.city), repo, locate)
        val refresh = refreshed.locate(automatic = true)
        await { refresh.isCompleted && refreshed.state.value.data!!.liveStates[0] is StationLiveState.Ready }

        assertEquals(quanzhou, refreshed.city)
        assertEquals("泉州定位站", refreshed.state.value.data!!.stations.single().name)
        assertEquals("54", refreshed.state.value.data!!.arrivals.getValue(0).single().name)
        assertTrue(refreshed.state.value.data!!.cityResolved)
        assertFalse("新首页不继承厦门地铁入口", refreshed.state.value.data!!.hasMetro)
        assertEquals(quanzhouPosition, refreshed.state.value.data!!.position)
        assertEquals(quanzhouPosition, graph.recentHomePosition())
        assertEquals("三十秒内重建首页无需再次定位", 1, locations.get())
        assertEquals("判城和新首页只请求一份原始 106", listOf(quanzhou.name), server.nearbyCities.toList())
        assertTrue(server.publicCommands.containsAll(listOf("115", "209")))
        assertFalse(refreshed.state.value is UiState.Error)

        // 确认后即使下一次定位落到厦门，换城冷却也不能立刻问回来。
        val border = home(quanzhou, repository(Server(coveredCity = xiamen.name))) { xiamenPosition }
        val next = border.locate()
        await { next.isCompleted }
        assertEquals(xiamen, graph.locatedCity.value)
        assertNull(graph.autoCity.pendingSuggestion.value)
        assertCity(root, quanzhou)
    }

    @Test fun `忽略清除建议并在下一次真实106确认后仍保持原城且无建议`() {
        val root = root()
        val server = Server()
        val repo = repository(server)
        val home = home(xiamen, repo) { quanzhouPosition }
        val first = home.locate(automatic = true)
        await { first.isCompleted }
        val suggestion = checkNotNull(graph.autoCity.pendingSuggestion.value)

        val ignore = graph.ignoreCitySuggestion(suggestion)
        await { ignore.isCompleted }
        assertFalse(ignore.isCancelled)
        assertNull(graph.autoCity.pendingSuggestion.value)
        assertCity(root, xiamen)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertFalse("忽略后的旧按钮不能再提交换城", runBlocking { graph.autoCity.accept(suggestion) })

        repo.clearCache()
        val next = home.locate(automatic = true)
        await { next.isCompleted }
        assertEquals(listOf(quanzhou.name, quanzhou.name), server.nearbyCities.toList())
        assertEquals(quanzhou, graph.locatedCity.value)
        assertNull("同目标抑制期间不能重新挂回建议", graph.autoCity.pendingSuggestion.value)
        assertCity(root, xiamen)
    }

    @Test fun `同城只更新定位且厦门原生与泉州站点到站链路保持可用`() {
        val root = root()
        for ((city, position) in listOf(xiamen to xiamenPosition, quanzhou to quanzhouPosition)) {
            runBlocking { graph.prefs.setCurrentCity(city.key) }
            await { root.state.value.data?.city == city }
            val server = Server(coveredCity = city.name)
            val home = home(city, repository(server)) { position }
            val job = home.locate()
            await {
                job.isCompleted && home.state.value.data!!.liveStates[0] is StationLiveState.Ready &&
                    home.state.value.data!!.hasMetro == city.isXiamen
            }

            assertCity(root, city)
            assertEquals(city, graph.locatedCity.value)
            assertNull(graph.autoCity.pendingSuggestion.value)
            assertTrue(home.state.value.data!!.cityResolved)
            assertEquals(city.isXiamen, home.state.value.data!!.hasMetro)
            if (city.isXiamen) {
                assertEquals("厦门测试车", home.state.value.data!!.arrivals.getValue(0).single().plate)
                assertEquals(1, server.nativePaths.count { it == "nearestExactStation" })
                assertTrue(server.nativePaths.containsAll(listOf("exactStationDetail", "stationLineBus")))
                assertTrue(server.nearbyCities.isEmpty())
            } else {
                assertEquals(listOf(quanzhou.name), server.nearbyCities.toList())
                assertEquals("54", home.state.value.data!!.arrivals.getValue(0).single().name)
            }
            assertFalse(home.state.value is UiState.Error)
        }
    }

    @Test fun `106在途手选别城不会被旧结果或新首页立即顶回`() =
        assertManualSelectionWins(zhangzhou, quanzhouPosition)

    @Test fun `106在途重选相同key也必须废弃旧票据并抑制新建议`() =
        assertManualSelectionWins(xiamen, quanzhouPosition)

    @Test fun `厦门原生判城在途手选别城不会被顶回`() =
        assertManualSelectionWins(zhangzhou, xiamenPosition)

    @Test fun `厦门原生判城在途重选相同key也废弃旧结果`() =
        assertManualSelectionWins(xiamen, xiamenPosition)

    @Test fun `已有建议时手选立即清除且旧确认按钮不能覆盖选择`() {
        val root = root()
        val repo = repository(Server())
        val original = home(xiamen, repo) { quanzhouPosition }
        val locating = original.locate(automatic = true)
        await { locating.isCompleted }
        val suggestion = checkNotNull(graph.autoCity.pendingSuggestion.value)

        select(root, zhangzhou)
        assertNull(graph.autoCity.pendingSuggestion.value)
        val stale = graph.acceptCitySuggestion(suggestion)
        await { stale.isCompleted }
        assertCity(root, zhangzhou)

        val fresh = home(zhangzhou, repo) { quanzhouPosition }
        val next = fresh.locate(automatic = true)
        await { next.isCompleted }
        assertEquals(quanzhou, graph.locatedCity.value)
        assertNull("手选后禁止向其他任何目标提出建议", graph.autoCity.pendingSuggestion.value)
        assertCity(root, zhangzhou)

        val elsewhere = home(zhangzhou, repository(Server(coveredCity = xiamen.name))) { xiamenPosition }
        val changed = elsewhere.locate()
        await { changed.isCompleted }
        assertEquals(xiamen, graph.locatedCity.value)
        assertNull("手选抑制涵盖不同于原建议的目标", graph.autoCity.pendingSuggestion.value)
        assertCity(root, zhangzhou)
    }

    @Test fun `暂停不可取消定位后手选再回旧vm新定位只更新定位城且旧坐标不污染共享缓存`() {
        val root = root()
        val gate = Gate()
        val locations = AtomicInteger()
        val server = Server()
        val home = home(xiamen, repository(server)) {
            if (locations.incrementAndGet() == 1) withContext(NonCancellable) {
                gate.hold()
                xiamenPosition
            } else quanzhouPosition
        }
        val old = home.locate(automatic = true)
        try {
            await { gate.started.isCompleted }
            home.pauseLocation()
            assertTrue(old.isCancelled)
            assertNull(graph.recentHomePosition())
            select(root, zhangzhou)
            select(root, xiamen)

            val fresh = home.locate(automatic = true)
            assertNotSame(old, fresh)
            await { fresh.isCompleted && home.state.value.data!!.hasMetro }
            assertEquals("旧定位未完成时必须真正发起新定位", 2, locations.get())
            assertFalse(old.isCompleted)
            assertCity(root, xiamen)
            assertEquals(quanzhou, graph.locatedCity.value)
            assertNull(graph.autoCity.pendingSuggestion.value)
            assertEquals(quanzhouPosition, home.state.value.data!!.position)
            assertEquals(quanzhouPosition, graph.recentHomePosition())
            assertEquals(listOf(quanzhou.name), server.nearbyCities.toList())
            val settled = home.state.value.data

            gate.release.complete(Unit)
            await { old.isCompleted }
            assertEquals("旧定位不能覆盖新首页状态", settled, home.state.value.data)
            assertEquals("旧定位不能污染共享位置缓存", quanzhouPosition, graph.recentHomePosition())
            assertEquals(quanzhou, graph.locatedCity.value)
            assertNull(graph.autoCity.pendingSuggestion.value)
            assertCity(root, xiamen)
            assertEquals(listOf(quanzhou.name), server.nearbyCities.toList())
            assertFalse(home.state.value is UiState.Error)
        } finally {
            gate.release.complete(Unit)
        }
    }

    @Test fun `空覆盖超五公里网络和解析异常均不建议不换城且不显示后台错误`() {
        val root = root()
        val cases = listOf(
            "空覆盖" to Server(coveredCity = null),
            "超五公里" to Server(distance = 5_001.0),
            "网络异常" to Server(networkFailure = true),
            "解析异常" to Server(malformed = true)
        )
        for ((label, server) in cases) {
            val home = home(xiamen, repository(server)) { quanzhouPosition }
            val job = home.locate(automatic = true)
            await { job.isCompleted }
            assertCity(root, xiamen)
            assertNull(label, graph.locatedCity.value)
            assertNull(label, graph.autoCity.pendingSuggestion.value)
            assertTrue(label, quanzhou.name in server.nearbyCities)
            assertFalse(label, home.state.value.data!!.cityResolved)
            assertFalse(label, home.state.value is UiState.Error)
            if (server.networkFailure || server.malformed) {
                assertEquals("异常不能继续尝试其他候选", setOf(quanzhou.name), server.nearbyCities.toSet())
            }
        }
    }

    @Test fun `精度差或系统缓存位置不判城但仍走当前城市附近查询`() {
        val root = root()
        for (position in listOf(quanzhouPosition.copy(accuracy = 1_001f), quanzhouPosition.copy(fromLastKnown = true))) {
            val server = Server()
            val home = home(xiamen, repository(server)) { position }
            val job = home.locate()
            await { job.isCompleted }
            assertCity(root, xiamen)
            assertNull(graph.locatedCity.value)
            assertNull(graph.autoCity.pendingSuggestion.value)
            assertEquals(position, home.state.value.data!!.position)
            assertFalse(home.state.value.data!!.cityResolved)
            assertTrue("不可靠位置不发起候选城市 106", server.nearbyCities.isEmpty())
            assertEquals(listOf("nearestExactStation"), server.nativePaths.toList())
            assertFalse(home.state.value is UiState.Error)
        }
    }

    @Test fun `定位超时和权限异常在自动或手动定位时均静默保留原城和首页`() {
        val root = root()
        val server = Server()
        var failure: Exception = BusException(BusException.Kind.NETWORK, "定位超时")
        val home = home(xiamen, repository(server)) { throw failure }
        await { home.state.value.data!!.hasMetro }
        home.denied()
        val previous = home.state.value.data
        for (automatic in listOf(true, false)) {
            for (error in listOf(BusException(BusException.Kind.NETWORK, "定位超时"), SecurityException("没有定位权限"))) {
                failure = error
                val job = home.locate(automatic)
                await { job.isCompleted }
                assertCity(root, xiamen)
                assertEquals(previous, home.state.value.data)
                assertNull(graph.autoCity.pendingSuggestion.value)
                assertNull(graph.locatedCity.value)
                assertNull(graph.recentHomePosition())
                assertFalse(home.state.value is UiState.Error)
                assertFalse(home.state.value is UiState.Loading)
            }
        }
        assertEquals(0, server.requests.get())
    }

    private fun assertManualSelectionWins(manual: City, position: Position) {
        val root = root()
        val actual = if (position == xiamenPosition) xiamen else quanzhou
        val gate = Gate()
        val server = Server(coveredCity = actual.name, gate = gate)
        val repo = repository(server)
        val original = home(xiamen, repo) { position }
        val old = original.locate(automatic = true)
        try {
            await { gate.started.isCompleted }
            select(root, manual)
            assertNull(graph.autoCity.pendingSuggestion.value)
            gate.release.complete(Unit)
            await { old.isCompleted }
            assertCity(root, manual)
            assertNull("旧票据不能写回实际定位城市", graph.locatedCity.value)
            assertNull("旧票据不能产生换城建议", graph.autoCity.pendingSuggestion.value)

            val fresh = home(checkNotNull(root.state.value.data!!.city), repo) { position }
            val next = fresh.locate(automatic = true)
            await { next.isCompleted }
            assertEquals(manual, fresh.city)
            assertEquals("新票据仍能确认真实所在地", actual, graph.locatedCity.value)
            assertNull("手选后新首页立即定位也不打扰用户", graph.autoCity.pendingSuggestion.value)
            assertCity(root, manual)
            assertFalse(fresh.state.value is UiState.Error)
        } finally {
            gate.release.complete(Unit)
        }
    }

    private fun root(): RootViewModel = keep("root", RootViewModel(graph)).also { root ->
        await { root.state.value.data?.city == xiamen }
    }

    private fun select(root: RootViewModel, city: City) {
        val completed = CompletableDeferred<Unit>()
        val job = root.city(city) { completed.complete(Unit) }
        await { job.isCompleted && completed.isCompleted && root.state.value.data?.city == city }
        assertCity(root, city)
    }

    private fun assertCity(root: RootViewModel, city: City) {
        assertEquals(city.key, runBlocking { graph.prefs.currentCityKey.first() })
        assertEquals(city, root.state.value.data!!.city)
        assertFalse(root.state.value is UiState.Error)
    }

    private fun home(city: City, repo: BusRepository, locate: suspend () -> Position): HomeViewModel =
        keep("home:${city.key}", HomeViewModel(graph, city, { repo }, locate))

    private fun <T : ViewModel> keep(key: String, vm: T): T = vm.also { store.put(key, it) }

    private class Gate {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        suspend fun hold() { started.complete(Unit); release.await() }
    }

    private class Server(
        val coveredCity: String? = "泉州市",
        val distance: Double = 277.0,
        val networkFailure: Boolean = false,
        val malformed: Boolean = false,
        val gate: Gate? = null
    ) {
        val requests = AtomicInteger()
        val nearbyCities = ConcurrentLinkedQueue<String>()
        val publicCommands = ConcurrentLinkedQueue<String>()
        val nativePaths = ConcurrentLinkedQueue<String>()
        fun publicStation() = """{"name":"泉州定位站","lat":24.8741,"lon":118.5977,"dis":$distance}"""
        fun nativeStation() =
            """{"name":"厦门定位站","stationNo":"XM-1","gcjLat":24.4798,"gcjLng":118.0894,"distance":$distance,"relativeStationNoList":["XM-1"],"lineList":[{"lineName":"1","upperOrDownInLine":"1","euStation":"终点"}]}"""
    }

    private fun repository(server: Server): BusRepository {
        val engine = MockEngine { request ->
            server.requests.incrementAndGet()
            val path = request.url.encodedPath.substringAfterLast('/')
            val response = if (path == "ApiData.do") {
                val form = request.body as FormDataContent
                assertEquals(ContentType.Application.FormUrlEncoded, form.contentType.withoutParameters())
                val params = form.formData
                val cityName = checkNotNull(params["CITYNAME"])
                server.publicCommands += checkNotNull(params["CMD"])
                when (val command = params["CMD"]) {
                    "106" -> {
                        assertEquals(setOf("CMD", "CITYNAME", "LAT", "LNG"), params.names())
                        server.nearbyCities += cityName
                        if (cityName == server.coveredCity) server.gate?.hold()
                        if (server.networkFailure) throw IOException("测试：106 离线")
                        if (server.malformed) """{"status":1,"data":{}}"""
                        else {
                            val stations = if (cityName == server.coveredCity) server.publicStation() else ""
                            """{"status":1,"data":[$stations]}"""
                        }
                    }
                    "115" ->
                        """{"status":1,"data":[{"lineName":"54","upperOrDown":"1","stationOrder":3,"from":"起点","to":"终点","neartext":"2站","neardis":"2分钟"}]}"""
                    "209" -> """{"status":1,"info":[${server.publicStation()}]}"""
                    else -> error("未预期的公共请求：$command")
                }
            } else {
                server.nativePaths += path
                when (path) {
                    "nearestExactStation" -> {
                        if (server.coveredCity == "厦门市") server.gate?.hold()
                        val stations = if (server.coveredCity == "厦门市") server.nativeStation() else ""
                        """{"code":0,"data":[$stations]}"""
                    }
                    "exactStationDetail" -> """{"code":0,"data":${server.nativeStation()}}"""
                    "stationLineBus" ->
                        """{"code":200,"data":[{"lineName":"1","upDown":"1","endStationName":"终点","carNo":"厦门测试车","remainNum":2,"remainDist":200}]}"""
                    else -> error("未预期的厦门请求：$path")
                }
            }
            respond(response, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }
        val http = HttpClient(engine).also { clients += it }
        return BusRepository(XmbusClient("0123456789abcdef0123456789abcdef", http), ZsgjClient(http))
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        do {
            shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MILLISECONDS)
            if (condition()) return
            Thread.sleep(10)
        } while (System.nanoTime() < deadline)
        fail("等待首页建议、定位或 Root 城市刷新超时")
    }
}
