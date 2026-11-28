package com.yll682.houche

import android.app.Application
import com.yll682.houche.core.*
import com.yll682.houche.data.*
import kotlinx.coroutines.*

class HoucheApp : Application() {
    lateinit var graph: AppGraph
        private set
    override fun onCreate() {
        super.onCreate()
        RefreshPolicy.init(this)
        graph = AppGraph(this)
    }
}

class AppGraph(
    app: Application,
    // 地铁页优先请求在线站表；内置快照供等待时展示、断网兜底与离线搜索。
    val metro: Metro = Metro(openIndex = { app.assets.open("metro-cities.json") }) { app.assets.open("metro.json") }
) {
    private val located = kotlinx.coroutines.flow.MutableStateFlow<City?>(null)
    val locatedCity: kotlinx.coroutines.flow.StateFlow<City?> = located
    fun setLocatedCity(city: City) { located.value = city }
    val cities = Cities { app.assets.open("cities.json") }
    val cityCentroids = CityCentroids { app.assets.open("city-centroids.json") }
    val metroRemote = MetroRemote()
    val metroRealtime = MetroRealtimeRemote()
    val prefs = Prefs(app)
    val autoCity = AutoCityController(prefs, ::setLocatedCity)
    val location = LocationProvider(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var homePosition: Pair<Long, Position>? = null
    fun recentHomePosition(): Position? =
        homePosition?.takeIf { System.nanoTime() - it.first < 30_000_000_000L }?.second
    fun rememberHomePosition(position: Position) { homePosition = System.nanoTime() to position }
    // 按钮提交属于进程作用域，首页因 city.key 重建时不会中断写入。
    fun acceptCitySuggestion(suggestion: CitySuggestion) = scope.launch {
        try { autoCity.accept(suggestion) }
        catch (error: Exception) {
            if (error is CancellationException) throw error
            android.util.Log.w("Houche", "确认切换城市失败", error)
        }
    }
    fun ignoreCitySuggestion(suggestion: CitySuggestion) = scope.launch { autoCity.ignore(suggestion) }
    fun undoAutomaticCity(change: AutomaticCityChange) = scope.launch {
        try { autoCity.undo(change) }
        catch (error: Exception) {
            if (error is CancellationException) throw error
            android.util.Log.w("Houche", "撤销自动选城失败", error)
        }
    }
    fun dismissAutomaticCityNotice(change: AutomaticCityChange) = scope.launch { autoCity.dismissNotice(change) }
    // 进程级初始化，不在主线程读资源或 DataStore。
    private var pending = initialize()
    private fun initialize() = scope.async {
        cities.all()
        BusRepository(XmbusClient(prefs.deviceId()))
    }
    fun restoreSearches(snapshot: SearchRemoval): Deferred<Unit> = scope.async { prefs.restoreSearches(snapshot) }
    suspend fun repository(): BusRepository = pending.await()
    fun retryInitialization() { if (pending.isCancelled) pending = initialize() }
}
