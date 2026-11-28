package com.yll682.houche.ui.screens.home

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.AppGraph
import com.yll682.houche.RootViewModel
import com.yll682.houche.core.*
import com.yll682.houche.data.AutoCityController
import com.yll682.houche.data.AutomaticCityChange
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
import org.robolectric.util.ReflectionHelpers
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** 真实 Home、Root 和资源；判城只依赖厦门、泉州两个点，公交 HTTP 全部由 MockEngine 接管。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeAutoCityTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = ViewModelStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val clients = mutableListOf<HttpClient>()
    private lateinit var graph: AppGraph
    private lateinit var xiamen: City
    private lateinit var quanzhou: City
    private val quanzhouPosition = Position(24.8741, 118.5977, accuracy = 20f)
    private val xiamenPosition = Position(24.4798, 118.0894, accuracy = 20f)

    @Before fun prepare() = runBlocking {
        graph = AppGraph(app)
        val cities = graph.cities.all()
        xiamen = cities.single { it.name == "厦门市" }
        quanzhou = cities.single { it.name == "泉州市" }
        graph.autoCity.select(xiamen)
    }

    @After fun clear() {
        scope.cancel()
        store.clear()
        clients.forEach { it.close() }
    }

    @Test fun `手选厦门后三十分钟内不建议期满判城仅建议确认后通知Root刷新新首页并支持全局撤销`() {
        val now = AtomicLong()
        // AppGraph 未暴露时钟注入入口，只替换为注入单调时钟的真实协调器。
        ReflectionHelpers.setField(graph, "autoCity", AutoCityController(graph.prefs, graph::setLocatedCity) { now.get() })
        runBlocking { graph.autoCity.select(xiamen) }
        val root = keep("root", RootViewModel(graph))
        await { root.state.value.data?.city == xiamen }
        val server = Server()
        val repo = repository(server)
        val locations = AtomicInteger()
        val locate: suspend () -> Position = { locations.incrementAndGet(); quanzhouPosition }
        val original = home(xiamen, repo, locate)
        val notice = nextChange()

        now.set(TimeUnit.MINUTES.toNanos(30) - 1)
        val suppressed = original.locate(automatic = true)
        await { suppressed.isCompleted && original.state.value.data!!.hasMetro }

        assertEquals(xiamen.key, currentKey())
        assertEquals(xiamen, root.state.value.data!!.city)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertEquals(quanzhouPosition, original.state.value.data!!.position)
        assertFalse(original.state.value.data!!.cityResolved)
        assertNull("手选后三十分钟内即使判出泉州也不能提出建议", graph.autoCity.pendingSuggestion.value)
        assertNull(graph.autoCity.pendingNotice.value)
        assertFalse("抑制期内判城不能发出已换城事件", notice.isCompleted)
        assertEquals("抑制期内确实完成泉州 106 判城", listOf(quanzhou.name), server.nearbyCities.toList())
        assertEquals("首页继续按手选的厦门查询附近站点", listOf("nearestExactStation"), server.nativePaths.toList())

        now.incrementAndGet()
        assertNull("抑制到期本身不能自动挂回建议", graph.autoCity.pendingSuggestion.value)
        // 主动定位绕过三十秒坐标缓存，验证到期后的新定位只产生建议。
        val locating = original.locate()
        await { locating.isCompleted }

        val suggestion = checkNotNull(graph.autoCity.pendingSuggestion.value)
        assertEquals(xiamen, suggestion.previous)
        assertEquals(quanzhou, suggestion.city)
        assertEquals(xiamen.key, currentKey())
        assertEquals(xiamen, root.state.value.data!!.city)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertEquals(quanzhouPosition, original.state.value.data!!.position)
        assertFalse(original.state.value.data!!.cityResolved)
        assertTrue("确认前仍展示厦门附近站点查询的空结果", original.state.value.data!!.stations.isEmpty())
        assertEquals("抑制到期后确实再次取得新定位", 2, locations.get())
        assertNull("仅有建议时不能发布已换城通知", graph.autoCity.pendingNotice.value)
        assertFalse("用户确认前不能发出已换城事件", notice.isCompleted)
        assertFalse(original.state.value is UiState.Error)

        val accept = graph.acceptCitySuggestion(suggestion)
        await { accept.isCompleted && notice.isCompleted && root.state.value.data?.city == quanzhou }

        assertFalse(accept.isCancelled)
        val change = runBlocking { notice.await() }
        assertEquals(xiamen, change.previous)
        assertEquals(quanzhou, change.city)
        assertSame(change, graph.autoCity.pendingNotice.value)
        assertNull(graph.autoCity.pendingSuggestion.value)
        assertEquals(quanzhou.key, currentKey())

        val newCity = checkNotNull(root.state.value.data!!.city)
        val refreshed = home(newCity, repo, locate)
        val unexpected = nextChange()
        val refresh = refreshed.locate(automatic = true)
        await { refresh.isCompleted && refreshed.state.value.data!!.liveStates[0] is StationLiveState.Ready }

        assertEquals(quanzhou, refreshed.city)
        assertEquals("泉州定位站", refreshed.state.value.data!!.stations.single().name)
        assertEquals("54", refreshed.state.value.data!!.arrivals.getValue(0).single().name)
        assertEquals(quanzhouPosition, refreshed.state.value.data!!.position)
        assertTrue(refreshed.state.value.data!!.cityResolved)
        assertFalse("新城市首页不继承厦门地铁入口", refreshed.state.value.data!!.hasMetro)
        assertEquals("新城首页复用最后一次定位的三十秒坐标，避免重建后重复定位", 2, locations.get())
        assertEquals("判城与新首页复用同一份原始 106 响应", listOf(quanzhou.name), server.nearbyCities.toList())
        assertNull(graph.autoCity.pendingSuggestion.value)
        assertFalse(unexpected.isCompleted)
        assertFalse(refreshed.state.value is UiState.Error)

        val undo = graph.undoAutomaticCity(change)
        await { undo.isCompleted && root.state.value.data?.city == xiamen }
        assertFalse(undo.isCancelled)
        assertEquals(xiamen.key, currentKey())
        assertEquals("撤销保留实际定位城市", quanzhou, graph.locatedCity.value)
        assertNull(graph.autoCity.pendingSuggestion.value)
        assertNull(graph.autoCity.pendingNotice.value)
        assertFalse("撤销不产生另一条自动换城通知", unexpected.isCompleted)
    }

    @Test fun `当前泉州定位仍在泉州只发一次106且不换票据不发通知`() {
        runBlocking { graph.autoCity.select(quanzhou) }
        val before = runBlocking { checkNotNull(graph.autoCity.begin(quanzhou)) }
        val server = Server()
        val home = home(quanzhou, repository(server)) { quanzhouPosition }
        val notice = nextChange()

        val job = home.locate(automatic = true)
        await { job.isCompleted && home.state.value.data!!.liveStates[0] is StationLiveState.Ready }

        assertEquals(quanzhou.key, currentKey())
        assertEquals(quanzhou, graph.locatedCity.value)
        val after = runBlocking { checkNotNull(graph.autoCity.begin(quanzhou)) }
        assertEquals(before.revision, after.revision)
        assertEquals(before.savedKey, after.savedKey)
        assertTrue(home.state.value.data!!.cityResolved)
        assertEquals(listOf(quanzhou.name), server.nearbyCities.toList())
        assertFalse(notice.isCompleted)
        assertFalse(home.state.value is UiState.Error)
    }

    @Test fun `同在厦门保留原生站点与到站链路且不重复附近查询`() {
        val before = runBlocking { checkNotNull(graph.autoCity.begin(xiamen)) }
        val server = Server(coveredCity = xiamen.name)
        val home = home(xiamen, repository(server)) { xiamenPosition }
        val notice = nextChange()

        val job = home.locate(automatic = true)
        await { job.isCompleted && home.state.value.data!!.liveStates[0] is StationLiveState.Ready && home.state.value.data!!.hasMetro }

        assertEquals(xiamen.key, currentKey())
        val after = runBlocking { checkNotNull(graph.autoCity.begin(xiamen)) }
        assertEquals(before.revision, after.revision)
        assertEquals(before.savedKey, after.savedKey)
        assertEquals("厦门定位站", home.state.value.data!!.stations.single().name)
        assertEquals("厦门测试车", home.state.value.data!!.arrivals.getValue(0).single().plate)
        assertEquals(1, server.nativePaths.count { it == "nearestExactStation" })
        assertTrue(server.nativePaths.containsAll(listOf("exactStationDetail", "stationLineBus")))
        assertTrue("厦门判城仍使用原生接口", server.nearbyCities.isEmpty())
        assertFalse(notice.isCompleted)
        assertFalse(home.state.value is UiState.Error)
    }

    @Test fun `后台与手动定位超时或权限异常都静默保留城市和已有首页状态`() {
        val server = Server()
        var failure: Exception = BusException(BusException.Kind.NETWORK, "定位超时，请重试或手动选择城市")
        val home = home(xiamen, repository(server)) { throw failure }
        await { home.state.value.data!!.hasMetro }
        home.denied()
        val previous = home.state.value.data
        val notice = nextChange()

        for (automatic in listOf(true, false)) {
            for (error in listOf(failure, SecurityException("请先允许定位权限"))) {
                failure = error
                val job = home.locate(automatic = automatic)
                await { job.isCompleted }
                assertEquals(xiamen.key, currentKey())
                assertEquals(previous, home.state.value.data)
                assertFalse(home.state.value is UiState.Error)
                assertFalse(home.state.value is UiState.Loading)
            }
        }

        assertNull(graph.locatedCity.value)
        assertNull(graph.recentHomePosition())
        assertEquals(0, server.requests.get())
        assertFalse(notice.isCompleted)
    }

    @Test fun `精度超过一千米不判城但首页仍查询当前城市附近`() {
        val position = quanzhouPosition.copy(accuracy = 1_001f)
        assertUnreliablePositionDoesNotSwitch(position)
    }

    @Test fun `系统上次定位即使精度很好也不能跨城`() {
        val position = quanzhouPosition.copy(fromLastKnown = true)
        assertUnreliablePositionDoesNotSwitch(position)
    }

    @Test fun `所有106都返回空数组时保持当前城市且不显示错误`() {
        val server = Server(coveredCity = null)
        val home = home(xiamen, repository(server)) { quanzhouPosition }
        val notice = nextChange()

        val job = home.locate(automatic = true)
        await { job.isCompleted }

        assertEquals(xiamen.key, currentKey())
        assertNull(graph.locatedCity.value)
        assertTrue("确实尝试了泉州的 106 判城", quanzhou.name in server.nearbyCities)
        assertTrue(home.state.value.data!!.stations.isEmpty())
        assertFalse(home.state.value.data!!.cityResolved)
        assertFalse(home.state.value is UiState.Error)
        assertFalse(notice.isCompleted)
    }

    @Test fun `106有站但最近距离超过五公里时不能切城`() {
        val server = Server(distance = 5_001.0)
        val home = home(xiamen, repository(server)) { quanzhouPosition }
        val notice = nextChange()

        val job = home.locate(automatic = true)
        await { job.isCompleted }

        assertEquals(xiamen.key, currentKey())
        assertNull(graph.locatedCity.value)
        assertTrue(quanzhou.name in server.nearbyCities)
        assertFalse(home.state.value.data!!.cityResolved)
        assertFalse(home.state.value is UiState.Error)
        assertFalse(notice.isCompleted)
    }

    @Test fun `106网络故障后不继续猜其他公共城市也不显示后台错误`() {
        val server = Server(failNearby = true)
        val home = home(xiamen, repository(server)) { quanzhouPosition }
        val notice = nextChange()

        val job = home.locate(automatic = true)
        await { job.isCompleted }

        assertEquals(xiamen.key, currentKey())
        assertNull(graph.locatedCity.value)
        assertEquals("允许同一请求重试，但故障后不能继续按别城判定", setOf(quanzhou.name), server.nearbyCities.toSet())
        assertFalse(home.state.value is UiState.Error)
        assertFalse(notice.isCompleted)
    }

    @Test fun `106挂起期间手动切别城后旧Home不能自动覆盖`() {
        val manual = runBlocking { graph.cities.all().single { it.name == "漳州市" } }
        assertManualSelectionWins(manual)
    }

    @Test fun `106挂起期间手动重选厦门后旧Home也不能自动覆盖`() {
        assertManualSelectionWins(xiamen)
    }

    @Test fun `暂停挂起定位后手选别城再回厦门会发起新定位但不换城不建议且旧结果不能写回`() {
        val manual = runBlocking { graph.cities.all().single { it.name == "漳州市" } }
        val gate = Gate()
        val locations = AtomicInteger()
        val server = Server()
        val home = home(xiamen, repository(server)) {
            if (locations.incrementAndGet() == 1) withContext(NonCancellable) {
                gate.started.complete(Unit)
                gate.release.await()
                xiamenPosition
            } else quanzhouPosition
        }
        val old = home.locate(automatic = true)
        try {
            await { gate.started.isCompleted }
            home.pauseLocation()
            assertTrue("暂停立即取消旧任务，即使底层定位尚未返回", old.isCancelled)
            assertNull("旧定位未返回时没有可复用的共享坐标", graph.recentHomePosition())
            assertFalse(home.state.value is UiState.Loading)
            runBlocking {
                graph.autoCity.select(manual)
                graph.autoCity.select(xiamen)
            }
            val notice = nextChange()

            val fresh = home.locate(automatic = true)
            assertNotSame("重新进入不能复用尚未返回的旧 Job", old, fresh)
            await { fresh.isCompleted && home.state.value.data!!.hasMetro }

            assertEquals("尚无已完成的缓存位置，必须真正再次定位", 2, locations.get())
            assertFalse("旧定位仍被闸门挂起", old.isCompleted)
            assertEquals("新定位不能覆盖手选的厦门", xiamen.key, currentKey())
            assertEquals(quanzhou, graph.locatedCity.value)
            assertEquals(quanzhouPosition, home.state.value.data!!.position)
            assertEquals(quanzhouPosition, graph.recentHomePosition())
            assertFalse(home.state.value.data!!.cityResolved)
            assertEquals("新票据真正完成泉州 106 判城", listOf(quanzhou.name), server.nearbyCities.toList())
            assertEquals("新定位仍按当前厦门查询附近站点", listOf("nearestExactStation"), server.nativePaths.toList())
            assertNull("手选抑制期间新定位不能提出建议", graph.autoCity.pendingSuggestion.value)
            assertNull(graph.autoCity.pendingNotice.value)
            assertFalse("新定位只更新定位城市，不发布已换城事件", notice.isCompleted)
            val settled = home.state.value

            gate.release.complete(Unit)
            await { old.isCompleted }

            assertTrue("旧定位返回后仍然是已取消任务", old.isCancelled)
            assertEquals(xiamen.key, currentKey())
            assertEquals(quanzhou, graph.locatedCity.value)
            assertEquals("旧定位晚返回不能覆盖新首页状态与坐标", settled, home.state.value)
            assertEquals("旧定位晚返回也不能污染共享位置缓存", quanzhouPosition, graph.recentHomePosition())
            assertEquals("旧结果作废后不能重新发起定位", 2, locations.get())
            assertEquals(listOf(quanzhou.name), server.nearbyCities.toList())
            assertEquals("旧定位不能继续查询厦门站点", listOf("nearestExactStation"), server.nativePaths.toList())
            assertNull("旧结果不能挂回换城建议", graph.autoCity.pendingSuggestion.value)
            assertNull(graph.autoCity.pendingNotice.value)
            assertFalse(home.state.value is UiState.Error)
            assertFalse("旧结果不能发布已换城事件", notice.isCompleted)
        } finally {
            gate.release.complete(Unit)
        }
    }

    private fun assertUnreliablePositionDoesNotSwitch(position: Position) {
        val server = Server()
        val home = home(xiamen, repository(server)) { position }
        val notice = nextChange()

        val job = home.locate(automatic = true)
        await { job.isCompleted }

        assertEquals(xiamen.key, currentKey())
        assertNull(graph.locatedCity.value)
        assertEquals(position, home.state.value.data!!.position)
        assertFalse(home.state.value.data!!.cityResolved)
        assertTrue("不使用不可靠位置对其他城市发 106 判城请求", server.nearbyCities.isEmpty())
        assertEquals("保留当前城市附近站点路径", 1, server.nativePaths.count { it == "nearestExactStation" })
        assertFalse(home.state.value is UiState.Error)
        assertFalse(notice.isCompleted)
    }

    private fun assertManualSelectionWins(manual: City) {
        val gate = Gate()
        val server = Server(gate = gate)
        val home = home(xiamen, repository(server)) { quanzhouPosition }
        val notice = nextChange()
        val job = home.locate(automatic = true)
        try {
            await { gate.started.isCompleted }
            runBlocking { graph.autoCity.select(manual) }
            gate.release.complete(Unit)
            await { job.isCompleted }

            assertEquals(manual.key, currentKey())
            assertNull("旧票据不能写入定位城市", graph.locatedCity.value)
            assertFalse(home.state.value is UiState.Error)
            assertFalse(notice.isCompleted)
        } finally {
            gate.release.complete(Unit)
        }
    }

    private fun home(city: City, repo: BusRepository, locate: suspend () -> Position): HomeViewModel =
        keep("home:${city.key}", HomeViewModel(graph, city, { repo }, locate))

    private fun <T : ViewModel> keep(key: String, vm: T): T = vm.also { store.put(key, it) }
    private fun currentKey(): String? = runBlocking { graph.prefs.currentCityKey.first() }
    private fun nextChange(): Deferred<AutomaticCityChange> =
        scope.async(start = CoroutineStart.UNDISPATCHED) { graph.autoCity.changes.first() }

    private class Gate {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
    }

    private class Server(
        val coveredCity: String? = "泉州市",
        val distance: Double = 277.0,
        val failNearby: Boolean = false,
        val gate: Gate? = null
    ) {
        val requests = AtomicInteger()
        val nearbyCities = ConcurrentLinkedQueue<String>()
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
                when (val command = params["CMD"]) {
                    "106" -> {
                        assertEquals(setOf("CMD", "CITYNAME", "LAT", "LNG"), params.names())
                        server.nearbyCities += cityName
                        if (server.gate != null) {
                            server.gate.started.complete(Unit)
                            server.gate.release.await()
                        }
                        if (server.failNearby) throw IOException("离线测试：106 网络不可用")
                        val stations = if (cityName == server.coveredCity) server.publicStation() else ""
                        """{"status":1,"msg":"success","data":[$stations]}"""
                    }
                    "115" -> {
                        val name = if (cityName == "厦门市") "1" else "54"
                        """{"status":1,"data":[{"lineName":"$name","upperOrDown":"1","stationOrder":3,"from":"起点","to":"终点","neartext":"2站","neardis":"2分钟"}]}"""
                    }
                    "209" -> """{"status":1,"info":[${server.publicStation()}]}"""
                    else -> error("未预期的公共查询：$command")
                }
            } else {
                server.nativePaths += path
                when (path) {
                    "nearestExactStation" -> {
                        val stations = if (server.coveredCity == "厦门市") server.nativeStation() else ""
                        """{"code":0,"data":[$stations]}"""
                    }
                    "exactStationDetail" -> """{"code":0,"data":${server.nativeStation()}}"""
                    "stationLineBus" ->
                        """{"code":200,"data":[{"lineName":"1","upDown":"1","endStationName":"终点","carNo":"厦门测试车","remainNum":2,"remainDist":200}]}"""
                    else -> error("未预期的厦门查询：$path")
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
        fail("等待首页自动选城或 Root 城市刷新超时")
    }
}
