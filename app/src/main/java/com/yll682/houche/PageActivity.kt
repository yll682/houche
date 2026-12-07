package com.yll682.houche

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yll682.houche.core.City
import com.yll682.houche.core.LineSummary
import com.yll682.houche.core.Route
import com.yll682.houche.core.RouteStation
import com.yll682.houche.core.Station
import com.yll682.houche.ui.components.BulletinCenter
import com.yll682.houche.ui.components.BulletinHost
import com.yll682.houche.ui.components.LocalBulletinCenter
import com.yll682.houche.ui.components.LocalSheetHost
import com.yll682.houche.ui.components.SheetHost
import com.yll682.houche.ui.components.SheetHostLayer
import com.yll682.houche.ui.components.UndoBulletin
import com.yll682.houche.ui.screens.line.LineRoute
import com.yll682.houche.ui.screens.line.LineViewModel
import com.yll682.houche.ui.screens.search.SearchRoute
import com.yll682.houche.ui.screens.search.SearchViewModel
import com.yll682.houche.ui.screens.station.StationRoute
import com.yll682.houche.ui.screens.station.StationViewModel
import com.yll682.houche.ui.screens.timetable.TimetableRoute
import com.yll682.houche.ui.screens.timetable.TimetableViewModel
import com.yll682.houche.ui.screens.vehicle.VehicleRoute
import com.yll682.houche.ui.screens.vehicle.VehicleViewModel
import com.yll682.houche.ui.theme.HoucheTheme
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull

@Serializable
sealed interface Screen {
    @Serializable data object Home : Screen
    @Serializable data class Search(val city: City) : Screen
    @Serializable data class Line(val city: City, val line: LineSummary, val station: Station? = null) : Screen
    @Serializable data class Stop(val city: City, val station: Station) : Screen
    @Serializable data class Times(val city: City, val route: Route) : Screen
    @Serializable data class Vehicle(val city: City, val route: Route, val plate: String, val boarding: RouteStation?) : Screen
}

internal val screenJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Composable
internal fun ComponentActivity.HoucheActivityContent(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    SideEffect {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    HoucheTheme(dynamicColor = false) { content() }
}

@Composable
internal fun HoucheHostShell(
    graph: AppGraph,
    content: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current
    val bulletin = remember { BulletinCenter() }
    val sheetHost = remember { SheetHost() }
    val pageLifecycle = LocalLifecycleOwner.current.lifecycle
    var citySwitchBulletin by remember { mutableStateOf<UndoBulletin?>(null) }
    var citySwitchRevision by remember { mutableLongStateOf(-1L) }
    // 仅订阅用户确认后的换城通知；repeatOnLifecycle(RESUMED) 确保多 Activity 下只有当前可见页弹出。
    LaunchedEffect(graph, pageLifecycle) {
        pageLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            graph.autoCity.pendingNotice.collect { change ->
                if (change == null) {
                    if (bulletin.current === citySwitchBulletin) bulletin.dismiss()
                    citySwitchBulletin = null
                    citySwitchRevision = -1L
                } else if (citySwitchRevision != change.revision || bulletin.current !== citySwitchBulletin || citySwitchBulletin == null) {
                    bulletin.show(
                        context.getString(R.string.city_switched, change.city.name),
                        undo = { graph.undoAutomaticCity(change) },
                        commit = { graph.dismissAutomaticCityNotice(change) }
                    )
                    citySwitchBulletin = bulletin.current
                    citySwitchRevision = change.revision
                }
            }
        }
    }
    CompositionLocalProvider(LocalBulletinCenter provides bulletin, LocalSheetHost provides sheetHost) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                content()
                SheetHostLayer(sheetHost)
                BulletinHost(
                    bulletin,
                    Modifier.align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                )
            }
        }
    }
}

class PageActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as HoucheApp).graph
        val screen = resolveScreen(intent, graph)
        if (screen == null || screen is Screen.Home) {
            finish()
            return
        }
        when (screen) {
            is Screen.Times -> graph.rememberRoute(screen.city, screen.route)
            is Screen.Vehicle -> graph.rememberRoute(screen.city, screen.route)
            else -> Unit
        }
        setContent {
            HoucheActivityContent {
                HoucheHostShell(graph) {
                    PageContent(screen, graph)
                }
            }
        }
    }

    @Composable
    private fun PageContent(screen: Screen, graph: AppGraph) {
        when (screen) {
            Screen.Home -> Unit
            is Screen.Search -> SearchRoute(
                model { SearchViewModel(graph, screen.city) },
                back = { finish() },
                line = { openPage(Screen.Line(screen.city, it)) },
                station = { openPage(Screen.Stop(screen.city, it)) },
                metro = { lineId -> openMetro(lineId, screen.city) }
            )
            is Screen.Line -> LineRoute(
                model { LineViewModel(graph, screen.city, screen.line, screen.station) },
                back = { finish() },
                timetable = { openPage(Screen.Times(screen.city, it)) },
                openVehicle = { route, plate, boarding -> openPage(Screen.Vehicle(screen.city, route, plate, boarding)) }
            )
            is Screen.Stop -> StationRoute(
                model { StationViewModel(graph, screen.city, screen.station) },
                back = { finish() },
                line = { line, stop -> openPage(Screen.Line(screen.city, line, stop)) },
                metro = { lineId -> openMetro(lineId, screen.city) }
            )
            is Screen.Times -> TimetableRoute(
                model { TimetableViewModel(graph, screen.city, screen.route) },
                back = { finish() }
            )
            is Screen.Vehicle -> VehicleRoute(
                model { VehicleViewModel(graph, screen.city, screen.route, screen.plate, screen.boarding) },
                back = { finish() },
                share = { text, title ->
                    startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, text)
                            },
                            title
                        )
                    )
                }
            )
        }
    }

    private fun openPage(screen: Screen) {
        startActivity(createIntent(this, screen))
    }

    private fun openMetro(lineId: String, city: City?) {
        startActivity(MainActivity.createMetroIntent(this, lineId, city))
    }

    companion object {
        internal const val EXTRA_SCREEN_JSON = "com.yll682.houche.extra.SCREEN_JSON"
        internal const val EXTRA_SCREEN_KEY = "com.yll682.houche.extra.SCREEN_KEY"
        internal const val MAX_INLINE_SCREEN_BYTES = 128 * 1024

        fun createIntent(context: Context, screen: Screen): Intent {
            require(screen !is Screen.Home) { "PageActivity does not host Screen.Home" }
            val graph = (context.applicationContext as? HoucheApp)?.graph
            when (screen) {
                is Screen.Times -> graph?.rememberRoute(screen.city, screen.route)
                is Screen.Vehicle -> graph?.rememberRoute(screen.city, screen.route)
                else -> Unit
            }
            val encoded = screenJson.encodeToString(Screen.serializer(), screen)
            return Intent(context, PageActivity::class.java).apply {
                if (encoded.toByteArray(Charsets.UTF_8).size <= MAX_INLINE_SCREEN_BYTES) {
                    putExtra(EXTRA_SCREEN_JSON, encoded)
                } else {
                    graph?.putScreenPayload(screen)?.let { putExtra(EXTRA_SCREEN_KEY, it) }
                    encodeCompactFallback(screen)?.let { putExtra(EXTRA_SCREEN_JSON, it) }
                }
            }
        }

        internal fun resolveScreen(intent: Intent?, graph: AppGraph?): Screen? {
            if (intent == null) return null
            intent.getStringExtra(EXTRA_SCREEN_KEY)?.let { key ->
                graph?.getScreenPayload(key)?.let { return it }
            }
            val encoded = intent.getStringExtra(EXTRA_SCREEN_JSON) ?: return null
            return runCatching { screenJson.decodeFromString(Screen.serializer(), encoded) }.getOrNull()
        }

        private fun encodeCompactFallback(screen: Screen): String? {
            val candidates = when (screen) {
                is Screen.Times -> listOf(screen.copy(route = compactRoute(screen.route)))
                is Screen.Vehicle -> listOf(screen.copy(route = compactRoute(screen.route)))
                is Screen.Line -> listOf(screen.copy(station = screen.station?.let { compactStation(it, includeLines = false) }))
                is Screen.Stop -> listOf(
                    screen.copy(station = compactStation(screen.station, includeLines = true)),
                    screen.copy(station = compactStation(screen.station, includeLines = false))
                )
                is Screen.Search, Screen.Home -> listOf(screen)
            }
            return candidates.firstNotNullOfOrNull { candidate ->
                val encoded = screenJson.encodeToString(Screen.serializer(), candidate)
                encoded.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_INLINE_SCREEN_BYTES }
            }
        }

        private fun compactRoute(route: Route) = route.copy(
            operatingPeriods = JsonNull,
            path = JsonNull,
            companies = JsonNull,
            relatedRoutes = JsonNull
        )

        private fun compactStation(station: Station, includeLines: Boolean) = station.copy(
            lines = if (includeLines) station.lines else emptyList(),
            platforms = emptyList()
        )
    }
}
