package com.yll682.houche.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import java.io.InputStream
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// 仅内置本地城市与上游支持列表的交集；坐标为 GCJ02，核心层通过流读取以保持纯 JVM。
class CityCentroids(private val openAsset: () -> InputStream) {
    private data class Point(val key: String, val name: String, val lat: Double, val lng: Double)
    private val mutex = Mutex()
    private var cached: List<Point>? = null

    private suspend fun all(): List<Point> = withContext(Dispatchers.IO) {
        mutex.withLock {
            cached ?: try {
                val raw = openAsset().bufferedReader(Charsets.UTF_8).use { BusNetwork.json.parseToJsonElement(it.readText()) }
                val entries = raw as? JsonArray ?: throw BusException(BusException.Kind.UPSTREAM, "城市坐标资料格式无效")
                entries.mapNotNull { item ->
                    val key = item.s("key")
                    val name = item.s("name")
                    val lat = item.d("lat") ?: return@mapNotNull null
                    val lng = item.d("lng") ?: return@mapNotNull null
                    if (key.isBlank() || name.isBlank() || item.s("level") !in setOf("city", "province") ||
                        !validCentroidCoordinates(lat, lng)) null else Point(key, name, lat, lng)
                }.distinctBy { it.key to it.name }.also { cached = it }
            } catch (error: Exception) { throw failure(error, "城市坐标资料加载失败") }
        }
    }

    suspend fun candidates(cities: List<City>, lat: Double, lng: Double, limit: Int = 3): List<City> {
        if (limit <= 0 || !validCentroidCoordinates(lat, lng)) return emptyList()
        val points = all().associateBy { it.key to it.name }
        return cities.filter { '_' !in it.code }.distinctBy { it.key }.mapNotNull { city ->
            val point = points[city.key to city.name] ?: return@mapNotNull null
            city to haversineMeters(lat, lng, point.lat, point.lng)
        }.sortedBy { it.second }.take(limit).map { it.first }
    }
}

private fun validCentroidCoordinates(lat: Double, lng: Double): Boolean =
    lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0

/** 球面距离单位为米；非法经纬度返回无穷大，不能成为附近城市的依据。 */
fun haversineMeters(lat: Double, lng: Double, otherLat: Double, otherLng: Double): Double {
    if (!validCentroidCoordinates(lat, lng) || !validCentroidCoordinates(otherLat, otherLng)) return Double.POSITIVE_INFINITY
    val latitudeSin = sin(Math.toRadians(otherLat - lat) / 2.0)
    val longitudeSin = sin(Math.toRadians(otherLng - lng) / 2.0)
    val halfChord = latitudeSin * latitudeSin +
        cos(Math.toRadians(lat)) * cos(Math.toRadians(otherLat)) * longitudeSin * longitudeSin
    return 2.0 * 6_371_008.8 * asin(sqrt(halfChord.coerceIn(0.0, 1.0)))
}
