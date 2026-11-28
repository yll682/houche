package com.yll682.houche.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Parameters
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.http.parseUrlEncodedParameters
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** 协议合成用例，全部离线；城市与 GCJ02 点表均通过字符串注入。 */
class CityResolutionTest {
    private val xiamen = City("xm", "厦门市", "0592")
    private val quanzhou = City("qz", "泉州市", "0595")
    private val fuzhou = City("fz", "福州市", "0591")
    private val beijing = City("bj", "北京市", "010")
    private val citiesJson = """[
        {"key":"bj","name":"北京市","code":"010"},
        {"key":"fz","name":"福州市","code":"0591"},
        {"key":"xm","name":"厦门市","code":"0592"},
        {"key":"qz","name":"泉州市","code":"0595"}
    ]"""
    private val xiamenPoint = """{"key":"xm","name":"厦门市","lat":24.4798,"lng":118.0894,"level":"city"}"""
    private val quanzhouPoint = """{"key":"qz","name":"泉州市","lat":24.8741,"lng":118.5977,"level":"city"}"""
    private val fuzhouPoint = """{"key":"fz","name":"福州市","lat":26.0745,"lng":119.2965,"level":"city"}"""
    private val beijingPoint = """{"key":"bj","name":"北京市","lat":39.9042,"lng":116.4074,"level":"province"}"""
    private val pointsJson get() = "[$beijingPoint,$fuzhouPoint,$xiamenPoint,$quanzhouPoint]"
    private fun cities(source: String = citiesJson) = Cities { source.byteInputStream() }
    private fun centroids(source: String = pointsJson) = CityCentroids { source.byteInputStream() }
    private fun client(reply: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine { reply(it) })
    private fun MockRequestHandleScope.json(value: String) =
        respond(value, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
    private fun repository(http: HttpClient, now: () -> Long = { 0L }) =
        BusRepository(XmbusClient("0123456789abcdef0123456789abcdef", http), ZsgjClient(http), now)
    private fun publicStations(data: String = "[]") = """{"status":1,"msg":"success","data":$data}"""
    private fun nativeStations(data: String) = """{"success":true,"code":0,"data":$data}"""
    private fun HttpRequestData.form(): Parameters {
        assertEquals(HttpMethod.Post, method)
        assertEquals("h5.mygolbs.com", url.host)
        assertEquals("/ApiData.do", url.encodedPath)
        val content = body as OutgoingContent.ByteArrayContent
        assertEquals(ContentType.Application.FormUrlEncoded.toString(), content.contentType.toString().substringBefore(';'))
        return content.bytes().decodeToString().parseUrlEncodedParameters()
    }
    private fun HttpRequestData.nearbyCity(): String {
        val form = form()
        assertEquals("106", form["CMD"])
        assertEquals(setOf("CMD", "CITYNAME", "LAT", "LNG"), form.names())
        assertEquals("24.8741", form["LAT"])
        assertEquals("118.5977", form["LNG"])
        return form["CITYNAME"]!!
    }

    @Test fun `球面距离单位为米且同点对称跨日界线均正确`() {
        assertEquals(0.0, haversineMeters(24.8741, 118.5977, 24.8741, 118.5977), 0.0)
        assertEquals(111_195.08, haversineMeters(0.0, 0.0, 1.0, 0.0), 0.1)
        val distance = haversineMeters(24.4798, 118.0894, 24.8741, 118.5977)
        assertTrue("厦门与泉州市中心约相距 70km", distance in 60_000.0..80_000.0)
        assertEquals(distance, haversineMeters(24.8741, 118.5977, 24.4798, 118.0894), 0.000001)
        assertEquals(222_390.16, haversineMeters(0.0, 179.0, 0.0, -179.0), 0.1)
        assertTrue(haversineMeters(90.0, 0.0, -90.0, 180.0).isFinite())
        assertEquals(Double.POSITIVE_INFINITY, haversineMeters(Double.NaN, 0.0, 0.0, 0.0), 0.0)
    }

    @Test fun `候选按距离排序默认只取三个并允许直辖市省级点`() = runBlocking {
        val source = cities().all()
        val points = centroids()
        assertEquals(listOf(quanzhou, xiamen, fuzhou), points.candidates(source, 24.8741, 118.5977))
        assertEquals(listOf(quanzhou, xiamen), points.candidates(source, 24.8741, 118.5977, 2))
        assertEquals(listOf(quanzhou, xiamen, fuzhou, beijing), points.candidates(source, 24.8741, 118.5977, 10))
        assertEquals(listOf(beijing), points.candidates(source, 39.9042, 116.4074, 1))
    }

    @Test fun `候选排除区县无坐标不匹配层级及畸形坐标`() = runBlocking {
        val source = cities("""[
            {"key":"xm","name":"厦门市","code":"0592"},
            {"key":"missing","name":"无坐标市","code":"001"},
            {"key":"county","name":"晋江市","code":"0595_01"},
            {"key":"district","name":"顺义区","code":"002"},
            {"key":"wrong-name","name":"原名市","code":"003"},
            {"key":"wrong-key","name":"同名市","code":"004"},
            {"key":"lat","name":"纬度无效市","code":"005"},
            {"key":"lng","name":"经度无效市","code":"006"},
            {"key":"nan","name":"非数值市","code":"007"},
            {"key":"infinity","name":"无穷市","code":"008"},
            {"key":"null","name":"缺值市","code":"009"}
        ]""").all()
        val points = centroids("""[
            $xiamenPoint,
            {"key":"county","name":"晋江市","lat":24.8741,"lng":118.5977,"level":"city"},
            {"key":"district","name":"顺义区","lat":24.8741,"lng":118.5977,"level":"district"},
            {"key":"wrong-name","name":"新名市","lat":24.8741,"lng":118.5977,"level":"city"},
            {"key":"other-key","name":"同名市","lat":24.8741,"lng":118.5977,"level":"city"},
            {"key":"lat","name":"纬度无效市","lat":91,"lng":118,"level":"city"},
            {"key":"lng","name":"经度无效市","lat":24,"lng":181,"level":"city"},
            {"key":"nan","name":"非数值市","lat":"NaN","lng":118,"level":"city"},
            {"key":"infinity","name":"无穷市","lat":24,"lng":"Infinity","level":"city"},
            {"key":"null","name":"缺值市","lat":null,"lng":118,"level":"city"},
            null,42,{},{"key":"","name":"","lat":24,"lng":118,"level":"city"}
        ]""")
        assertEquals(listOf(xiamen), points.candidates(source, 24.8741, 118.5977, 20))
    }

    @Test fun `点表并发加载一次并关闭输入流`() = runBlocking {
        val reads = AtomicInteger()
        val closes = AtomicInteger()
        val points = CityCentroids {
            reads.incrementAndGet()
            object : ByteArrayInputStream(pointsJson.toByteArray()) {
                override fun close() { closes.incrementAndGet(); super.close() }
            }
        }
        val source = cities().all()
        val results = (1..12).map { async(Dispatchers.Default) { points.candidates(source, 24.8741, 118.5977) } }.awaitAll()
        assertTrue(results.all { it == listOf(quanzhou, xiamen, fuzhou) })
        assertEquals(1, reads.get())
        assertEquals(1, closes.get())
    }

    @Test fun `无效坐标或非正上限不加载点表`() = runBlocking {
        val points = CityCentroids { throw AssertionError("无效查询不应读取点表") }
        val source = cities().all()
        for ((lat, lng) in listOf(Double.NaN to 118.0, 24.0 to Double.POSITIVE_INFINITY, 91.0 to 118.0, 24.0 to -181.0)) {
            assertTrue(points.candidates(source, lat, lng).isEmpty())
        }
        assertTrue(points.candidates(source, 24.0, 118.0, 0).isEmpty())
        assertTrue(points.candidates(source, 24.0, 118.0, -1).isEmpty())
    }

    @Test fun `近站106确认泉州且判城不补发115`() = runBlocking {
        val calls = AtomicInteger()
        client { request ->
            calls.incrementAndGet()
            assertEquals(quanzhou.name, request.nearbyCity())
            json(publicStations("""[{"name":"近站","lat":"24.8741","lon":"118.5977","dis":"277"}]"""))
        }.use { http ->
            val result = repository(http).resolveCity(cities(), centroids(), 24.8741, 118.5977, xiamen.key, 20f)
            assertTrue(result.located)
            assertEquals(quanzhou, result.city)
            assertEquals("已按定位城市查询", result.message)
            assertNull(result.error)
            assertEquals(1, calls.get())
        }
    }

    @Test fun `空106表示未覆盖并按距离尝试下个候选`() = runBlocking {
        val requested = ConcurrentLinkedQueue<String>()
        client { request ->
            val name = request.nearbyCity()
            requested += name
            json(publicStations(if (name == quanzhou.name) "[]" else """[{"name":"近站","dis":200}]"""))
        }.use { http ->
            val result = repository(http).resolveCity(cities(), centroids("[$quanzhouPoint,$fuzhouPoint]"), 24.8741, 118.5977, xiamen.key)
            assertTrue(result.located)
            assertEquals(fuzhou, result.city)
            assertEquals(listOf(quanzhou.name, fuzhou.name), requested.toList())
        }
    }

    @Test fun `最近有效非负站距含5000米边界且不依赖列表顺序`() = runBlocking {
        for (distance in listOf(0.0, 5_000.0, 5_000.001)) {
            client { request ->
                assertEquals(quanzhou.name, request.nearbyCity())
                json(publicStations("""[
                    {"name":"负距离","dis":-1},{"name":"非数值","dis":"NaN"},
                    {"name":"无穷","dis":"Infinity"},{"name":"缺失"},
                    {"name":"远站","dis":20000},{"name":"有效站","dis":$distance}
                ]"""))
            }.use { http ->
                val result = repository(http).resolveCity(cities(), centroids("[$quanzhouPoint]"), 24.8741, 118.5977, xiamen.key)
                assertEquals("站距 $distance", distance <= 5_000.0, result.located)
                assertEquals(if (distance <= 5_000.0) quanzhou else xiamen, result.city)
            }
        }
    }

    @Test fun `全部空超距或无有效距离保持之前城市且不报错`() = runBlocking {
        for (data in listOf("[]", """[{"name":"远站","dis":5000.01}]""", """[{"name":"负距离","dis":-1},{"name":"缺失"},{"name":"无效","dis":"NaN"}]""")) {
            val requested = ConcurrentLinkedQueue<String>()
            client { request ->
                requested += request.nearbyCity()
                json(publicStations(data))
            }.use { http ->
                val result = repository(http).resolveCity(cities(), centroids("[$quanzhouPoint,$fuzhouPoint,$beijingPoint]"), 24.8741, 118.5977, xiamen.key)
                assertEquals(CityResolution(xiamen, false), result)
                assertEquals(listOf(quanzhou.name, fuzhou.name, beijing.name), requested.toList())
            }
        }
    }

    @Test fun `判城最多查询三个候选而不扫描更远城市`() = runBlocking {
        val requested = ConcurrentLinkedQueue<String>()
        client { request ->
            if (request.url.host == "app.xmbus.com") {
                requested += xiamen.name
                json(nativeStations("""[{"name":"远站","distance":8000}]"""))
            } else {
                val name = request.nearbyCity()
                requested += name
                json(publicStations(if (name == beijing.name) """[{"name":"近站","dis":1}]""" else "[]"))
            }
        }.use { http ->
            val result = repository(http).resolveCity(cities(), centroids(), 24.8741, 118.5977, xiamen.key)
            assertEquals(CityResolution(xiamen, false), result)
            assertEquals(listOf(quanzhou.name, xiamen.name, fuzhou.name), requested.toList())
        }
    }

    @Test fun `网络故障重试一次后立即结束而不查询下一候选`() = runBlocking {
        val requested = ConcurrentLinkedQueue<String>()
        client { request ->
            requested += request.nearbyCity()
            throw IOException("合成网络中断")
        }.use { http ->
            val result = repository(http).resolveCity(cities(), centroids(), 24.8741, 118.5977, xiamen.key)
            assertEquals(CityResolution(xiamen, false), result)
            assertEquals(listOf(quanzhou.name, quanzhou.name), requested.toList())
        }
    }

    @Test fun `上游拒绝或响应解析失败也立即结束候选查询`() = runBlocking {
        for (body in listOf(
            """{"status":0,"data":[]}""", "不是 JSON", """{"status":1}""",
            """{"status":1,"data":null}""", """{"status":1,"data":{}}""", """{"status":1,"data":"[]"}"""
        )) {
            val calls = AtomicInteger()
            client { request ->
                calls.incrementAndGet()
                assertEquals(quanzhou.name, request.nearbyCity())
                json(body)
            }.use { http ->
                val result = repository(http).resolveCity(cities(), centroids(), 24.8741, 118.5977, xiamen.key)
                assertEquals(CityResolution(xiamen, false), result)
                assertEquals(1, calls.get())
            }
        }
    }

    @Test fun `候选查询取消向上传播且不重试或尝试其他城市`() = runBlocking {
        val calls = AtomicInteger()
        client { request ->
            calls.incrementAndGet()
            assertEquals(quanzhou.name, request.nearbyCity())
            throw CancellationException("取消判城")
        }.use { http ->
            try {
                repository(http).resolveCity(cities(), centroids(), 24.8741, 118.5977, xiamen.key)
                fail("取消应传播给调用者")
            } catch (_: CancellationException) { }
            assertEquals(1, calls.get())
        }
    }

    @Test fun `无效或超过1000米的精度不加载点表也不发网络请求`() = runBlocking {
        val points = CityCentroids { throw AssertionError("低精度不应读取点表") }
        client { throw AssertionError("低精度不应发请求") }.use { http ->
            val repo = repository(http)
            for (accuracy in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f, 1_000.01f)) {
                assertEquals(CityResolution(xiamen, false), repo.resolveCity(cities(), points, 24.8741, 118.5977, xiamen.key, accuracy))
            }
        }
    }

    @Test fun `未知精度零精度与1000米边界允许判城`() = runBlocking {
        for (accuracy in listOf(null, 0f, 1_000f)) {
            val calls = AtomicInteger()
            client { request ->
                calls.incrementAndGet()
                assertEquals(quanzhou.name, request.nearbyCity())
                json(publicStations("""[{"name":"近站","dis":277}]"""))
            }.use { http ->
                val result = repository(http).resolveCity(cities(), centroids(), 24.8741, 118.5977, xiamen.key, accuracy)
                assertTrue(result.located)
                assertEquals(quanzhou, result.city)
                assertEquals(1, calls.get())
            }
        }
    }

    @Test fun `无效位置或无匹配坐标时保持当前城市且零请求`() = runBlocking {
        client { throw AssertionError("无候选不应发请求") }.use { http ->
            val repo = repository(http)
            for ((lat, lng) in listOf(Double.NaN to 118.0, 24.0 to Double.NEGATIVE_INFINITY, 91.0 to 118.0, 24.0 to 181.0)) {
                assertEquals(CityResolution(quanzhou, false), repo.resolveCity(cities(), centroids(), lat, lng, quanzhou.key))
            }
            assertEquals(CityResolution(quanzhou, false), repo.resolveCity(cities(), centroids("[]"), 24.8741, 118.5977, quanzhou.key))
            assertEquals(CityResolution(xiamen, false), repo.resolveCity(cities(), centroids("[]"), 24.8741, 118.5977))
        }
    }

    @Test fun `点表读取失败静默降级且允许下次重新加载`() = runBlocking {
        val reads = AtomicInteger()
        val points = CityCentroids {
            if (reads.incrementAndGet() == 1) throw IOException("合成资料读取失败")
            "[$quanzhouPoint]".byteInputStream()
        }
        val calls = AtomicInteger()
        client { request ->
            calls.incrementAndGet()
            assertEquals(quanzhou.name, request.nearbyCity())
            json(publicStations("""[{"name":"近站","dis":10}]"""))
        }.use { http ->
            val repo = repository(http)
            assertEquals(CityResolution(xiamen, false), repo.resolveCity(cities(), points, 24.8741, 118.5977, xiamen.key))
            assertEquals(0, calls.get())
            val retry = repo.resolveCity(cities(), points, 24.8741, 118.5977, xiamen.key)
            assertTrue(retry.located)
            assertEquals(quanzhou, retry.city)
            assertEquals(1, calls.get())
            assertEquals(2, reads.get())
        }
    }

    @Test fun `同城判定后首页复用106且保留前三站补线路与距离排序`() = runBlocking {
        val rawCalls = AtomicInteger()
        val enriched = ConcurrentLinkedQueue<String>()
        client { request ->
            val form = request.form()
            assertEquals(quanzhou.name, form["CITYNAME"])
            when (form["CMD"]) {
                "106" -> {
                    rawCalls.incrementAndGet()
                    json(publicStations("""[
                        {"name":"甲站","lat":24.87,"lon":118.59,"dis":30,"sameNum":2},
                        {"name":"乙站","lat":24.87,"lon":118.59,"dis":-1},
                        {"name":"丙站","lat":24.87,"lon":118.59,"dis":10},
                        {"name":"丁站","lat":24.87,"lon":118.59,"dis":20}
                    ]"""))
                }
                "115" -> {
                    enriched += form["STATIONNAME"]!!
                    json(publicStations("""[{"lineName":"1路","upperOrDown":"1","from":"起点","to":"终点","stationOrder":2}]"""))
                }
                else -> throw AssertionError("意外指令 ${form["CMD"]}")
            }
        }.use { http ->
            val repo = repository(http)
            val result = repo.resolveCity(cities(), centroids(), 24.8741, 118.5977, quanzhou.key)
            assertTrue(result.located)
            assertEquals(quanzhou, result.city)
            assertTrue(enriched.isEmpty())
            val stops = repo.nearby(quanzhou, 24.8741, 118.5977)
            assertEquals(1, rawCalls.get())
            assertEquals(setOf("甲站", "乙站", "丙站"), enriched.toSet())
            assertEquals(3, enriched.size)
            assertEquals(listOf("丙站", "丁站", "甲站", "乙站"), stops.map { it.name })
            assertEquals(LineSummary("1路", "1", "起点", "终点", 2), stops.first().lines.single())
            assertTrue(stops[1].lines.isEmpty())
            assertEquals(2, stops[2].sameNum)
            assertNull(stops.last().distance)
            assertEquals(stops, repo.nearby(quanzhou, 24.8741, 118.5977))
            assertEquals(1, rawCalls.get())
            assertEquals(3, enriched.size)
        }
    }

    @Test fun `厦门只用原生附近站路径并向首页复用站台和线路映射`() = runBlocking {
        val calls = AtomicInteger()
        client { request ->
            calls.incrementAndGet()
            assertEquals("app.xmbus.com", request.url.host)
            assertTrue(request.url.encodedPath.endsWith("/nearestExactStation"))
            assertEquals("24.4798", request.url.parameters["lat"])
            assertEquals("118.0894", request.url.parameters["lng"])
            assertEquals("8", request.url.parameters["num"])
            assertEquals("android", request.headers["client-type"])
            json(nativeStations("""[
                {"name":"远站","stationNo":"B","gcjLat":24.48,"gcjLng":118.10,"distance":900},
                {"name":"近站","stationNo":"A","gcjLat":24.4798,"gcjLng":118.0894,"distance":20,
                 "relativeStationNoList":["A","C"],"lineList":[{"lineName":"1路","upperOrDownInLine":"1",
                 "suStation":"起点","euStation":"终点","stationOrderInLine":2}]}
            ]"""))
        }.use { http ->
            val repo = repository(http)
            val result = repo.resolveCity(cities(), centroids(), 24.4798, 118.0894, xiamen.key)
            assertTrue(result.located)
            assertEquals(xiamen, result.city)
            val stops = repo.nearby(xiamen, 24.4798, 118.0894)
            assertEquals(listOf("近站", "远站"), stops.map { it.name })
            assertEquals("A", stops.first().number)
            assertEquals("GCJ02", stops.first().coordinateSystem)
            assertEquals(24.4798, stops.first().lat!!, 0.0)
            assertEquals(118.0894, stops.first().lng!!, 0.0)
            assertEquals(listOf("A", "C"), stops.first().platformNumbers)
            assertEquals(LineSummary("1路", "1", "起点", "终点", 2), stops.first().lines.single())
            assertEquals(1, calls.get())
        }
    }

    @Test fun `厦门原生无效距离不能误判且使用相同5000米上限`() = runBlocking {
        for (distance in listOf("-1", "\"NaN\"", "null", "5000", "5000.001")) {
            client {
                json(nativeStations("""[{"name":"站点","distance":$distance}]"""))
            }.use { http ->
                val result = repository(http).resolveCity(cities(), centroids("[$xiamenPoint]"), 24.4798, 118.0894, quanzhou.key)
                val accepted = distance == "5000"
                assertEquals("原生距离 $distance", accepted, result.located)
                assertEquals(if (accepted) xiamen else quanzhou, result.city)
            }
        }
    }

    @Test fun `厦门原生畸形站点列表也立即结束候选查询`() = runBlocking {
        val calls = AtomicInteger()
        client { request ->
            calls.incrementAndGet()
            assertEquals("app.xmbus.com", request.url.host)
            json(nativeStations("{}"))
        }.use { http ->
            val result = repository(http).resolveCity(cities(), centroids(), 24.4798, 118.0894, quanzhou.key)
            assertEquals(CityResolution(quanzhou, false), result)
            assertEquals(1, calls.get())
        }
    }

    @Test fun `首页原始站点或补线路阶段取消均向上传播`() = runBlocking {
        for (cancelCommand in listOf("106", "115")) {
            val commands = ConcurrentLinkedQueue<String>()
            client { request ->
                val command = request.form()["CMD"]!!
                commands += command
                if (command == cancelCommand) throw CancellationException("取消首页附近查询")
                json(publicStations("""[{"name":"近站","lat":24.87,"lon":118.59,"dis":10}]"""))
            }.use { http ->
                try {
                    repository(http).nearby(quanzhou, 24.8741, 118.5977)
                    fail("首页查询取消不能转成降级站点列表")
                } catch (_: CancellationException) { }
                assertEquals(if (cancelCommand == "106") listOf("106") else listOf("106", "115"), commands.toList())
            }
        }
    }

    @Test fun `原始请求缓存沿用十五秒有效期并可清除`() = runBlocking {
        val now = AtomicLong()
        val rawCalls = AtomicInteger()
        client { request ->
            val form = request.form()
            if (form["CMD"] == "106") {
                rawCalls.incrementAndGet()
                json(publicStations("""[{"name":"近站","dis":10}]"""))
            } else {
                assertEquals("115", form["CMD"])
                json(publicStations())
            }
        }.use { http ->
            val repo = repository(http, now::get)
            val source = cities()
            val points = centroids("[$quanzhouPoint]")
            repo.nearby(quanzhou, 24.8741, 118.5977)
            assertTrue(repo.resolveCity(source, points, 24.8741, 118.5977, xiamen.key).located)
            assertEquals(1, rawCalls.get())
            now.set(14_999_999_999L)
            assertTrue(repo.resolveCity(source, points, 24.8741, 118.5977, xiamen.key).located)
            assertEquals(1, rawCalls.get())
            now.incrementAndGet()
            assertTrue(repo.resolveCity(source, points, 24.8741, 118.5977, xiamen.key).located)
            repo.nearby(quanzhou, 24.8741, 118.5977)
            assertEquals(2, rawCalls.get())
            repo.clearCache()
            assertTrue(repo.resolveCity(source, points, 24.8741, 118.5977, xiamen.key).located)
            assertEquals(3, rawCalls.get())
        }
    }
}
