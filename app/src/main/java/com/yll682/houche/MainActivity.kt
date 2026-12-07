package com.yll682.houche

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yll682.houche.core.BusException
import com.yll682.houche.core.City
import com.yll682.houche.core.LineSummary
import com.yll682.houche.core.Route
import com.yll682.houche.core.ShareTarget
import com.yll682.houche.core.VehicleShareLink
import com.yll682.houche.ui.HomeTab
import com.yll682.houche.ui.StateViewModel
import com.yll682.houche.ui.UiState
import com.yll682.houche.ui.components.ErrorCard
import com.yll682.houche.ui.components.LocalSheetHost
import com.yll682.houche.ui.components.StateFeedback
import com.yll682.houche.ui.screens.city.CityRoute
import com.yll682.houche.ui.screens.home.HomeRoute
import com.yll682.houche.ui.screens.home.HomeViewModel
import com.yll682.houche.ui.screens.metro.MetroRoute
import com.yll682.houche.ui.screens.metro.MetroViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.lang.ref.WeakReference

class NavigationState : ViewModel() {
    internal var initialVehicleIntentHandled = false
    private var vehicleLinkJob: Job? = null
    var cityVisible by mutableStateOf(false)
    // 四个 Tab 共用首页宿主，切换时保留各自的 ViewModel。
    var segment by mutableIntStateOf(HomeTab.BUS)
    var pendingMetroLine by mutableStateOf<String?>(null)
    // 收藏站点可能来自别城，地铁保留来源城市，不改公交当前城市。
    var metroCity by mutableStateOf<City?>(null)

    fun home() {
        cityVisible = false
        segment = HomeTab.BUS
        pendingMetroLine = null
        metroCity = null
    }

    fun metro(line: String, city: City? = null) {
        home()
        segment = HomeTab.METRO
        metroCity = city
        pendingMetroLine = line
    }

    fun openVehicleLink(
        graph: AppGraph,
        uri: String,
        notify: (Int) -> Unit,
        openPage: (Screen) -> Unit
    ) {
        vehicleLinkJob?.cancel()
        val target = VehicleShareLink.parse(uri)
        if (target == null || target.direction.isEmpty()) {
            notify(R.string.vehicle_link_incomplete)
            return
        }
        if (target is ShareTarget.Vehicle) notify(R.string.vehicle_link_loading)
        vehicleLinkJob = viewModelScope.launch {
            try {
                val screen = withTimeout(20_000) {
                    // 城市先按行政 code 找；少数城市没有行政 code（分享链接里用的是内部编号），
                    // 只有在 code 一个都没命中时才按内部编号找。命中多个就是有歧义，不猜。
                    val all = graph.cities.all()
                    val byCode = all.filter { it.code == target.cityCode }
                    val matches = byCode.ifEmpty { all.filter { it.key == target.cityCode } }
                    if (matches.isEmpty()) {
                        notify(R.string.vehicle_link_city_not_found)
                        return@withTimeout null
                    }
                    if (matches.size > 1) {
                        notify(R.string.vehicle_link_incomplete)
                        return@withTimeout null
                    }
                    val city = matches.single()
                    // 线路页按名称与方向自行加载；深链入口不预查线路，也不要求车牌。
                    if (target is ShareTarget.Line) {
                        return@withTimeout Screen.Line(city, LineSummary(name = target.lineName, direction = target.direction))
                    }
                    target as ShareTarget.Vehicle
                    // 优先按 ID 匹配 AppGraph 近期缓存的同城完整线路；跨城线路绝不混用。
                    val known = graph.recentRoutesForCity(city.key).toMutableList()
                    if (target.lineId != null && known.none { it.id == target.lineId && it.direction == target.direction }) {
                        graph.prefs.trackedVehicle.first()?.takeIf { it.city.key == city.key }?.let { known.add(it.route) }
                    }
                    val route = resolveVehicleShareRoute(target, known) { name, direction ->
                        graph.repository().lineDetail(city, name, direction)
                    }
                    // 厦门 Route.direction 是请求值；实际方向必须由该方向站表证实。
                    if (route == null || (city.isXiamen && route.stations.isEmpty())) {
                        notify(R.string.vehicle_link_line_not_found)
                        null
                    } else {
                        graph.rememberRoute(city, route)
                        Screen.Vehicle(city, route, target.plate, boarding = null)
                    }
                }
                ensureActive()
                if (screen != null) {
                    cityVisible = false
                    openPage(screen)
                }
            } catch (timeout: TimeoutCancellationException) {
                // 被新链接取消的旧请求不能再提示超时或推入页面。
                ensureActive()
                notify(R.string.vehicle_link_failed)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                ensureActive()
                android.util.Log.w("Houche", "分享链接打开失败", error)
                notify(
                    if (error is BusException && error.message == "上游没有返回这条线路的资料") {
                        R.string.vehicle_link_line_not_found
                    } else {
                        R.string.vehicle_link_failed
                    }
                )
            }
        }
    }
}

/** 复用线路页的加载入口；有 ID 时只接受相同 ID，防止同名或旧链接打开别的线路。 */
internal suspend fun resolveVehicleShareRoute(
    target: ShareTarget.Vehicle,
    knownRoutes: List<Route>,
    lineDetail: suspend (String, String) -> Route
): Route? {
    if (target.direction != "1" && target.direction != "2") return null
    target.lineId?.let { id ->
        knownRoutes.firstOrNull { it.id == id && it.direction == target.direction && it.name.isNotBlank() }?.let { return it }
    }
    // BusRepository 目前只有 name + direction 入口，不把 ID 冒充 busLineName。
    if (target.lineName.isBlank()) return null
    return lineDetail(target.lineName, target.direction).takeIf { route ->
        route.name.isNotBlank() && route.direction == target.direction &&
            if (target.lineId != null) route.id == target.lineId else route.name == target.lineName
    }
}

data class RootData(val cities: List<City> = emptyList(), val city: City? = null)
class RootViewModel(val graph: AppGraph) : StateViewModel<RootData>(RootData()) {
    private var job: Job? = null
    init { load() }
    fun load() {
        job?.cancel()
        graph.retryInitialization()
        job = action {
            mutable.value = UiState.Loading(data)
            graph.repository()
            val all = graph.cities.all()
            graph.prefs.currentCityKey.collect { update(RootData(all, graph.cities.defaultCity(it))) }
        }
    }
    fun city(city: City, done: () -> Unit) = action { graph.autoCity.select(city); done() }
}

@Composable inline fun <reified T : ViewModel> model(key: String? = null, crossinline create: () -> T): T = viewModel(
    key = key,
    factory = object : ViewModelProvider.Factory {
        override fun <M : ViewModel> create(modelClass: Class<M>): M {
            @Suppress("UNCHECKED_CAST")
            return create() as M
        }
    }
)

class MainActivity : ComponentActivity() {
    private val navigation: NavigationState by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as HoucheApp).graph
        if (!navigation.initialVehicleIntentHandled) {
            navigation.initialVehicleIntentHandled = true
            handleMetroIntent(intent)
            handleVehicleIntent(intent)
        }
        setContent {
            HoucheActivityContent { HoucheRoot(graph) { finish() } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleMetroIntent(intent)
        handleVehicleIntent(intent)
    }

    private fun handleMetroIntent(intent: Intent?) {
        val lineId = intent?.getStringExtra(EXTRA_METRO_LINE)?.takeIf { it.isNotBlank() } ?: return
        val city = intent.getStringExtra(EXTRA_METRO_CITY)?.let { raw ->
            runCatching { screenJson.decodeFromString(City.serializer(), raw) }.getOrNull()
        }
        navigation.metro(lineId, city)
        intent.removeExtra(EXTRA_METRO_LINE)
        intent.removeExtra(EXTRA_METRO_CITY)
    }

    private fun handleVehicleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.dataString ?: return
        val context = applicationContext
        val activityRef = WeakReference(this)
        navigation.openVehicleLink(
            (application as HoucheApp).graph,
            uri,
            notify = { message -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show() },
            openPage = { screen ->
                val host = activityRef.get()
                if (host != null && !host.isFinishing && !host.isDestroyed) {
                    host.startActivity(PageActivity.createIntent(host, screen))
                }
            }
        )
    }

    companion object {
        const val EXTRA_METRO_LINE = "com.yll682.houche.extra.METRO_LINE"
        const val EXTRA_METRO_CITY = "com.yll682.houche.extra.METRO_CITY"

        fun createMetroIntent(context: Context, lineId: String, city: City? = null): Intent {
            return Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_METRO_LINE, lineId)
                if (city != null) {
                    putExtra(EXTRA_METRO_CITY, screenJson.encodeToString(City.serializer(), city))
                }
            }
        }
    }
}

@Composable private fun HoucheRoot(graph: AppGraph, exit: () -> Unit) {
    val root: RootViewModel = model { RootViewModel(graph) }
    val state by root.state.collectAsStateWithLifecycle()
    val located by graph.locatedCity.collectAsStateWithLifecycle()
    val data = state.data ?: RootData()
    val city = data.city
    val navigation: NavigationState = viewModel()
    val context = LocalContext.current
    val exitMessage = stringResource(R.string.exit_again)
    var lastBack by remember { mutableLongStateOf(0L) }

    fun open(screen: Screen) {
        context.startActivity(PageActivity.createIntent(context, screen))
    }

    HoucheHostShell(graph) {
        val hasSheet = LocalSheetHost.current?.hasSheet == true
        BackHandler(!navigation.cityVisible && !hasSheet) {
            if (navigation.segment != HomeTab.BUS) navigation.segment = HomeTab.BUS
            else {
                val now = SystemClock.elapsedRealtime()
                if (lastBack != 0L && now - lastBack < 2000) exit()
                else { lastBack = now; Toast.makeText(context, exitMessage, Toast.LENGTH_SHORT).show() }
            }
        }
        if (city == null) {
            Column(Modifier.safeDrawingPadding().padding(16.dp)) { StateFeedback(state) { root.load() } }
        } else {
            // 按城市留在首页的 Store 中；第一次进地铁前不加载站序。
            val metroCity = navigation.metroCity ?: city
            val metro: MetroViewModel? = if (navigation.segment == HomeTab.METRO || navigation.pendingMetroLine != null) {
                model(key = "metro-${metroCity.key}") { MetroViewModel(graph, metroCity) }
            } else null
            val pending = navigation.pendingMetroLine
            LaunchedEffect(metro, pending) {
                if (metro != null && pending != null) {
                    metro.selectLine(pending)
                    navigation.pendingMetroLine = null
                }
            }
            HomeRoute(
                model(key = city.key) { HomeViewModel(graph, city) },
                model(key = "settings-${city.key}") { com.yll682.houche.ui.screens.settings.SettingsViewModel(graph, city) },
                navigation.segment,
                { navigation.segment = it },
                { open(Screen.Search(city)) },
                { navigation.cityVisible = true },
                { c, l, s -> open(Screen.Line(c, l, s)) },
                { c, s -> open(Screen.Stop(c, s)) },
                metroContent = { if (metro != null) MetroRoute(metro) }
            )
            if (state is UiState.Error && !navigation.cityVisible) {
                Box(
                    Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    ErrorCard((state as UiState.Error).message) { root.load() }
                }
            }
            if (navigation.cityVisible) {
                CityRoute(
                    data.cities,
                    located,
                    { navigation.cityVisible = false },
                    error = (state as? UiState.Error)?.message,
                    failed = state is UiState.Error,
                    retry = { root.load() }
                ) { chosen ->
                    root.city(chosen) { navigation.cityVisible = false; navigation.home() }
                }
            }
        }
    }
}
