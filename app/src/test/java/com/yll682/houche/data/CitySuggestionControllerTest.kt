package com.yll682.houche.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.AppGraph
import com.yll682.houche.core.City
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/** 使用真实城市资源和 DataStore；只注入单调时钟，精确验证冷却及抑制边界。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CitySuggestionControllerTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val cooldown = TimeUnit.MINUTES.toNanos(5)
    private val suppression = TimeUnit.MINUTES.toNanos(30)
    private lateinit var graph: AppGraph
    private lateinit var controller: AutoCityController
    private lateinit var xiamen: City
    private lateinit var quanzhou: City
    private lateinit var zhangzhou: City
    private var now = 0L

    @Before fun prepare() = runBlocking {
        graph = AppGraph(app)
        val cities = graph.cities.all()
        xiamen = cities.single { it.name == "厦门市" }
        quanzhou = cities.single { it.name == "泉州市" }
        zhangzhou = cities.single { it.name == "漳州市" }
        now = 0L
        controller = AutoCityController(graph.prefs, graph::setLocatedCity) { now }
        // 初始化不经过手选入口，避免把三十分钟抑制带进每个用例。
        graph.prefs.setCurrentCity(xiamen.key)
    }

    @After fun clear() { scope.cancel() }

    @Test fun `判出异城只发布建议和定位城市而不写DataStore`() = runBlocking {
        assertNull(controller.pendingSuggestion.value)
        val check = currentCheck()
        val other = Prefs(app)

        assertTrue(controller.apply(check, quanzhou))

        val suggestion = checkNotNull(controller.pendingSuggestion.value)
        assertSame(suggestion, controller.pendingSuggestion.first())
        assertEquals(check.revision, suggestion.revision)
        assertEquals(xiamen.key, suggestion.savedKey)
        assertEquals(xiamen, suggestion.previous)
        assertEquals(quanzhou, suggestion.city)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertCurrentCity(xiamen)
        assertEquals("另一 Prefs 实例也必须仍读到原城市", xiamen.key, other.currentCityKey.first())
    }

    @Test fun `重复判出同一目标保留原建议票据和可用按钮`() = runBlocking {
        val first = suggest(quanzhou)
        now = TimeUnit.MINUTES.toNanos(1)

        controller.apply(currentCheck(), quanzhou)

        assertSame("重复定位不能换掉界面已持有的按钮票据", first, controller.pendingSuggestion.value)
        assertCurrentCity(xiamen)
        assertTrue(controller.accept(first))
        assertCurrentCity(quanzhou)
        assertNull(controller.pendingSuggestion.value)
    }

    @Test fun `接受建议才持久化换城且不能重复接受`() = runBlocking {
        val suggestion = suggest(quanzhou)

        assertTrue(controller.accept(suggestion))

        assertCurrentCity(quanzhou)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertNull(controller.pendingSuggestion.value)
        assertEquals(suggestion.revision + 1, currentCheck(quanzhou).revision)
        assertNull("旧首页不能再取得有效定位票据", controller.begin(xiamen))
        assertFalse("同一按钮不能重复提交", controller.accept(suggestion))
        assertCurrentCity(quanzhou)
    }

    @Test fun `忽略清除建议并保留当前城市及实际定位城市`() = runBlocking {
        val suggestion = suggest(quanzhou)

        controller.ignore(suggestion)

        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(xiamen)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertEquals(suggestion.revision + 1, currentCheck().revision)
        assertFalse("已经忽略的切换按钮失效", controller.accept(suggestion))
    }

    @Test fun `忽略同一目标抑制三十分钟且到边界后必须重新判城`() = runBlocking {
        val old = suggest(quanzhou)
        now = TimeUnit.MINUTES.toNanos(2)
        controller.ignore(old)
        val ignoredAt = now

        now = ignoredAt + suppression - 1
        assertFalse(controller.apply(currentCheck(), quanzhou))
        assertNull(controller.pendingSuggestion.value)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertCurrentCity(xiamen)

        now++
        assertNull("计时结束本身不能让旧建议重新出现", controller.pendingSuggestion.value)
        val fresh = suggest(quanzhou)
        assertNotSame(old, fresh)
        assertCurrentCity(xiamen)
    }

    @Test fun `忽略只抑制该目标而不妨碍提示其他城市`() = runBlocking {
        controller.ignore(suggest(quanzhou))
        now = 1L

        val suggestion = suggest(zhangzhou)

        assertEquals(zhangzhou, suggestion.city)
        assertEquals(zhangzhou, graph.locatedCity.value)
        assertCurrentCity(xiamen)
    }

    @Test fun `先后忽略不同目标时分别保留各自的三十分钟抑制`() = runBlocking {
        controller.ignore(suggest(quanzhou))
        now = 1L
        controller.ignore(suggest(zhangzhou))

        now = suppression - 1
        assertFalse(controller.apply(currentCheck(), quanzhou))
        assertNull(controller.pendingSuggestion.value)
        assertFalse(controller.apply(currentCheck(), zhangzhou))
        assertNull(controller.pendingSuggestion.value)

        now++
        assertFalse("漳州比泉州晚一纳秒被忽略，仍应处于抑制期", controller.apply(currentCheck(), zhangzhou))
        assertNull(controller.pendingSuggestion.value)
        assertEquals(quanzhou, suggest(quanzhou).city)
        assertCurrentCity(xiamen)
    }

    @Test fun `手选后旧在途定位失效且新首页立即定位也不能顶回所在地`() = runBlocking {
        val inFlight = currentCheck()
        val oldSuggestion = suggest(zhangzhou)

        controller.select(quanzhou)

        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(quanzhou)
        assertFalse("手选前取得的定位结果必须作废", controller.apply(inFlight, xiamen))
        assertEquals("旧结果也不能覆盖定位城市行", zhangzhou, graph.locatedCity.value)
        assertNull(controller.begin(xiamen))
        assertFalse(controller.accept(oldSuggestion))

        val newPage = currentCheck(quanzhou)
        assertTrue(newPage.revision > inFlight.revision)
        assertFalse("新首页刚拿到的有效定位也只能更新定位行", controller.apply(newPage, xiamen))
        assertEquals(xiamen, graph.locatedCity.value)
        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(quanzhou)
    }

    @Test fun `手选相同key也清除建议并作废在途定位和旧按钮`() = runBlocking {
        val inFlight = currentCheck()
        val suggestion = suggest(quanzhou)

        controller.select(xiamen)

        assertNull(controller.pendingSuggestion.value)
        assertFalse(controller.apply(inFlight, zhangzhou))
        assertEquals(quanzhou, graph.locatedCity.value)
        assertFalse(controller.accept(suggestion))
        val fresh = currentCheck()
        assertTrue(fresh.revision > inFlight.revision)
        assertFalse("重选同 key 也要开始手动抑制", controller.apply(fresh, zhangzhou))
        assertEquals(zhangzhou, graph.locatedCity.value)
        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(xiamen)
    }

    @Test fun `手选后任何目标都抑制三十分钟且边界后仅由新定位产生建议`() = runBlocking {
        now = TimeUnit.MINUTES.toNanos(3)
        controller.select(quanzhou)
        val selectedAt = now

        now = selectedAt + suppression - 1
        assertFalse(controller.apply(currentCheck(quanzhou), xiamen))
        assertEquals(xiamen, graph.locatedCity.value)
        assertFalse(controller.apply(currentCheck(quanzhou), zhangzhou))
        assertEquals(zhangzhou, graph.locatedCity.value)
        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(quanzhou)

        now++
        assertNull("抑制到期也必须等待新定位", controller.pendingSuggestion.value)
        val suggestion = suggest(xiamen, current = quanzhou)
        assertEquals(quanzhou, suggestion.previous)
        assertEquals(xiamen, graph.locatedCity.value)
        assertCurrentCity(quanzhou)
    }

    @Test fun `再次手选同key会重新起计三十分钟抑制`() = runBlocking {
        controller.select(quanzhou)
        now = suppression - TimeUnit.MINUTES.toNanos(1)
        controller.select(quanzhou)
        val reselectedAt = now

        now = suppression
        assertFalse(controller.apply(currentCheck(quanzhou), xiamen))
        assertNull(controller.pendingSuggestion.value)

        now = reselectedAt + suppression - 1
        assertFalse(controller.apply(currentCheck(quanzhou), zhangzhou))
        assertNull(controller.pendingSuggestion.value)

        now++
        assertEquals(xiamen, suggest(xiamen, current = quanzhou).city)
        assertCurrentCity(quanzhou)
    }

    @Test fun `接受后五分钟冷却期间只更新定位且边界后须新定位才提示`() = runBlocking {
        val suggestion = suggest(quanzhou)
        now = TimeUnit.MINUTES.toNanos(2)
        assertTrue(controller.accept(suggestion))
        val acceptedAt = now

        now = acceptedAt + cooldown - 1
        assertFalse(controller.apply(currentCheck(quanzhou), xiamen))
        assertEquals(xiamen, graph.locatedCity.value)
        assertFalse(controller.apply(currentCheck(quanzhou), zhangzhou))
        assertEquals(zhangzhou, graph.locatedCity.value)
        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(quanzhou)

        now++
        assertNull("冷却到期本身不能重新发布建议", controller.pendingSuggestion.value)
        assertEquals(xiamen, suggest(xiamen, current = quanzhou).city)
        assertCurrentCity(quanzhou)
    }

    @Test fun `再次接受建议会从本次换城重新起计五分钟冷却`() = runBlocking {
        assertTrue(controller.accept(suggest(quanzhou)))
        now = cooldown
        assertTrue(controller.accept(suggest(zhangzhou, current = quanzhou)))
        val acceptedAt = now

        now = acceptedAt + cooldown - 1
        assertFalse(controller.apply(currentCheck(zhangzhou), xiamen))
        assertEquals(xiamen, graph.locatedCity.value)
        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(zhangzhou)

        now++
        assertEquals(xiamen, suggest(xiamen, current = zhangzhou).city)
        assertCurrentCity(zhangzhou)
    }

    @Test fun `换城冷却期间手选仍会建立完整的任何建议抑制`() = runBlocking {
        assertTrue(controller.accept(suggest(quanzhou)))
        now = cooldown - 1

        controller.select(zhangzhou)
        val selectedAt = now

        now = selectedAt + cooldown
        assertFalse(controller.apply(currentCheck(zhangzhou), quanzhou))
        assertEquals(quanzhou, graph.locatedCity.value)
        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(zhangzhou)

        now = selectedAt + suppression - 1
        assertFalse(controller.apply(currentCheck(zhangzhou), xiamen))
        assertNull(controller.pendingSuggestion.value)
        now++
        assertEquals(xiamen, suggest(xiamen, current = zhangzhou).city)
        assertCurrentCity(zhangzhou)
    }

    @Test fun `同城只更新定位不产生建议也不启动额外冷却`() = runBlocking {
        val check = currentCheck()

        assertFalse(controller.apply(check, xiamen))

        assertNull(controller.pendingSuggestion.value)
        assertEquals(xiamen, graph.locatedCity.value)
        assertCurrentCity(xiamen)
        val fresh = currentCheck()
        assertEquals(check.revision, fresh.revision)
        assertEquals(check.savedKey, fresh.savedKey)
        assertEquals(quanzhou, suggest(quanzhou).city)
        assertCurrentCity(xiamen)
    }

    @Test fun `同城定位不会延长已有换城冷却或手选抑制`() = runBlocking {
        assertTrue(controller.accept(suggest(quanzhou)))
        now = cooldown - 1
        assertFalse(controller.apply(currentCheck(quanzhou), quanzhou))
        assertNull(controller.pendingSuggestion.value)

        now++
        assertEquals(xiamen, suggest(xiamen, current = quanzhou).city)
        controller.select(zhangzhou)
        val selectedAt = now

        now = selectedAt + suppression - 1
        assertFalse(controller.apply(currentCheck(zhangzhou), zhangzhou))
        assertNull(controller.pendingSuggestion.value)

        now++
        assertEquals(xiamen, suggest(xiamen, current = zhangzhou).city)
        assertCurrentCity(zhangzhou)
    }

    @Test fun `判回同城清除待确认建议且旧按钮不能再切换`() = runBlocking {
        val old = suggest(quanzhou)

        assertFalse(controller.apply(currentCheck(), xiamen))

        assertNull(controller.pendingSuggestion.value)
        assertEquals(xiamen, graph.locatedCity.value)
        assertFalse(controller.accept(old))
        assertCurrentCity(xiamen)
        val fresh = suggest(quanzhou)
        assertNotSame(old, fresh)
        controller.ignore(old)
        assertSame(fresh, controller.pendingSuggestion.value)
    }

    @Test fun `判城失败不提示不改偏好也不伪造定位城市`() = runBlocking {
        assertFalse(controller.apply(currentCheck(), null))

        assertNull(controller.pendingSuggestion.value)
        assertNull(graph.locatedCity.value)
        assertCurrentCity(xiamen)
        assertEquals(quanzhou, suggest(quanzhou).city)
    }

    @Test fun `后续判城失败清除旧建议且保留最后确认的定位城市`() = runBlocking {
        val old = suggest(quanzhou)

        assertFalse(controller.apply(currentCheck(), null))

        assertNull(controller.pendingSuggestion.value)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertFalse(controller.accept(old))
        assertCurrentCity(xiamen)
        assertEquals(zhangzhou, suggest(zhangzhou).city)
    }

    @Test fun `已经过期的首页不能取得定位票据`() = runBlocking {
        assertNull(controller.begin(quanzhou))

        assertNull(controller.pendingSuggestion.value)
        assertNull(graph.locatedCity.value)
        assertCurrentCity(xiamen)
    }

    @Test fun `其他Prefs改城后旧定位不能更新定位城市或产生建议`() = runBlocking {
        val check = currentCheck()
        Prefs(app).setCurrentCity(zhangzhou.key)

        assertFalse(controller.apply(check, quanzhou))

        assertNull(graph.locatedCity.value)
        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(zhangzhou)
        assertNull(controller.begin(xiamen))
    }

    @Test fun `接受建议的CAS不能覆盖其他Prefs刚选的新城市`() = runBlocking {
        val suggestion = suggest(quanzhou)
        Prefs(app).setCurrentCity(zhangzhou.key)

        assertFalse(controller.accept(suggestion))

        assertCurrentCity(zhangzhou)
        assertEquals(quanzhou, graph.locatedCity.value)
    }

    @Test fun `旧建议的按钮不能覆盖或清掉后来判出的新目标`() = runBlocking {
        val old = suggest(quanzhou)
        val fresh = suggest(zhangzhou)
        assertNotSame(old, fresh)

        controller.ignore(old)

        assertSame(fresh, controller.pendingSuggestion.value)
        assertFalse(controller.accept(old))
        assertSame(fresh, controller.pendingSuggestion.value)
        assertCurrentCity(xiamen)
        assertEquals(zhangzhou, graph.locatedCity.value)
        assertTrue(controller.accept(fresh))
        assertCurrentCity(zhangzhou)
        assertNull(controller.pendingSuggestion.value)
    }

    @Test fun `字段完全相同的另一个对象也不能冒充当前建议票据`() = runBlocking {
        val suggestion = suggest(quanzhou)
        val other = CitySuggestion(
            suggestion.revision, suggestion.savedKey, suggestion.previous, suggestion.city
        )

        assertFalse(controller.accept(other))
        controller.ignore(other)

        assertSame(suggestion, controller.pendingSuggestion.value)
        assertCurrentCity(xiamen)
        assertTrue(controller.accept(suggestion))
        assertCurrentCity(quanzhou)
    }

    @Test fun `同目标抑制结束后新建议不受旧按钮延迟回调影响`() = runBlocking {
        val old = suggest(quanzhou)
        controller.ignore(old)
        now = suppression
        val fresh = suggest(quanzhou)

        controller.ignore(old)

        assertSame(fresh, controller.pendingSuggestion.value)
        assertFalse(controller.accept(old))
        assertSame(fresh, controller.pendingSuggestion.value)
        assertCurrentCity(xiamen)
        assertTrue(controller.accept(fresh))
        assertCurrentCity(quanzhou)
    }

    @Test fun `手选同key后的新建议不受手选前旧按钮影响`() = runBlocking {
        val old = suggest(quanzhou)
        controller.select(xiamen)
        now = suppression
        val fresh = suggest(quanzhou)

        assertFalse(controller.accept(old))
        controller.ignore(old)

        assertSame(fresh, controller.pendingSuggestion.value)
        assertCurrentCity(xiamen)
        assertTrue(controller.accept(fresh))
        assertCurrentCity(quanzhou)
    }

    @Test fun `忽略建议会作废此前在途的其他目标判城`() = runBlocking {
        val suggestion = suggest(quanzhou)
        val inFlight = currentCheck()

        controller.ignore(suggestion)

        assertFalse(controller.apply(inFlight, zhangzhou))
        assertNull(controller.pendingSuggestion.value)
        assertEquals(quanzhou, graph.locatedCity.value)
        assertCurrentCity(xiamen)
        assertTrue(currentCheck().revision > inFlight.revision)
        assertEquals(zhangzhou, suggest(zhangzhou).city)
    }

    @Test fun `旧revision的判城失败不能清除新建议或覆盖定位城市`() = runBlocking {
        val inFlight = currentCheck()
        controller.ignore(suggest(quanzhou))
        val fresh = suggest(zhangzhou)

        assertFalse(controller.apply(inFlight, null))

        assertSame(fresh, controller.pendingSuggestion.value)
        assertEquals(zhangzhou, graph.locatedCity.value)
        assertCurrentCity(xiamen)
    }

    @Test fun `接受建议在CAS已存后取消仍完成清理票据和五分钟冷却`() = runBlocking {
        val suggestion = suggest(quanzhou)
        val dispatcher = QueuedDispatcher()
        val accepting = scope.launch(dispatcher) { controller.accept(suggestion) }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var cancelledAfterCommit = false

        try {
            while (!accepting.isCompleted) {
                val resume = dispatcher.next(deadline)
                try {
                    // 取出但暂不执行返程任务，卡住 CAS 已存而控制器尚未清理的窗口。
                    if (!cancelledAfterCommit && graph.prefs.currentCityKey.first() == quanzhou.key) {
                        assertSame("取消时尚未清理原建议", suggestion, controller.pendingSuggestion.value)
                        accepting.cancel()
                        cancelledAfterCommit = true
                    }
                } finally {
                    // 断言失败时也必须放行不可取消提交，避免永久持锁。
                    resume.run()
                }
            }
        } finally {
            accepting.cancel()
            val cleanupDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!accepting.isCompleted) dispatcher.next(cleanupDeadline).run()
        }

        assertTrue("必须确实命中 CAS 已存而控制器未恢复的取消窗口", cancelledAfterCommit)
        assertTrue(accepting.isCancelled)
        assertCurrentCity(quanzhou)
        assertNull(controller.pendingSuggestion.value)
        assertEquals(suggestion.revision + 1, currentCheck(quanzhou).revision)
        assertFalse("取消不能留下可再次提交的旧按钮", controller.accept(suggestion))

        now = cooldown - 1
        assertFalse("取消后仍必须建立完整冷却", controller.apply(currentCheck(quanzhou), xiamen))
        assertEquals(xiamen, graph.locatedCity.value)
        assertNull(controller.pendingSuggestion.value)
        assertCurrentCity(quanzhou)

        now++
        assertEquals(xiamen, suggest(xiamen, current = quanzhou).city)
        assertCurrentCity(quanzhou)
    }

    private suspend fun currentCheck(city: City = xiamen): CityCheck =
        checkNotNull(controller.begin(city))

    private suspend fun suggest(city: City, current: City = xiamen): CitySuggestion {
        assertTrue("本次新定位应产生待确认建议", controller.apply(currentCheck(current), city))
        return checkNotNull(controller.pendingSuggestion.value)
    }

    private suspend fun assertCurrentCity(city: City) {
        assertEquals("当前 AppGraph 的偏好城市", city.key, graph.prefs.currentCityKey.first())
        assertEquals("新 Prefs 实例读回的偏好城市", city.key, Prefs(app).currentCityKey.first())
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = LinkedBlockingQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.add(block) }
        fun next(deadline: Long): Runnable =
            queue.poll((deadline - System.nanoTime()).coerceAtLeast(0L), TimeUnit.NANOSECONDS)
                ?: throw AssertionError("等待接受建议协程的排队任务超时")
    }
}
