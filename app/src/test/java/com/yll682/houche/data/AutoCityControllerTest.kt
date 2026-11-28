package com.yll682.houche.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.yll682.houche.AppGraph
import com.yll682.houche.core.City
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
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

/** 使用真实 DataStore；只替换单调时钟，不等待真实的五分钟。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutoCityControllerTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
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
        controller = AutoCityController(graph.prefs, graph::setLocatedCity) { now }
        controller.select(xiamen)
    }

    @After fun clear() { scope.cancel() }

    @Test fun `已经手选厦门仍能自动切泉州并发布包含原城市的通知`() = runBlocking {
        val notice = nextChange()
        val check = checkNotNull(controller.begin(xiamen))

        assertTrue(controller.apply(check, quanzhou))

        val change = withTimeout(5_000) { notice.await() }
        assertEquals(xiamen, change.previous)
        assertEquals(quanzhou, change.city)
        assertEquals(quanzhou.key, Prefs(app).currentCityKey.first())
        assertEquals(quanzhou, graph.locatedCity.value)
    }

    @Test fun `同城只更新定位行且不使票据失效也不启动防抖`() = runBlocking {
        val notice = nextChange()
        val check = checkNotNull(controller.begin(xiamen))

        assertFalse(controller.apply(check, xiamen))

        assertEquals(xiamen.key, graph.prefs.currentCityKey.first())
        assertEquals(xiamen, graph.locatedCity.value)
        val unchanged = checkNotNull(controller.begin(xiamen))
        assertEquals(check.revision, unchanged.revision)
        assertEquals(check.savedKey, unchanged.savedKey)
        assertFalse(notice.isCompleted)
        // 原票据仍可立即切到另一个城市，反向验证同城分支没有增加 revision 或启动冷却。
        assertTrue(controller.apply(check, quanzhou))
        assertEquals(quanzhou, withTimeout(5_000) { notice.await() }.city)
    }

    @Test fun `已经过期的页面城市不能取得新票据`() = runBlocking {
        val notice = nextChange()

        assertNull(controller.begin(quanzhou))

        assertEquals(xiamen.key, graph.prefs.currentCityKey.first())
        assertNull(graph.locatedCity.value)
        assertFalse(notice.isCompleted)
    }

    @Test fun `手动改选期间完成的旧定位不能覆盖新城市`() = runBlocking {
        val notice = nextChange()
        val old = checkNotNull(controller.begin(xiamen))
        controller.select(zhangzhou)

        assertFalse(controller.apply(old, quanzhou))

        assertEquals(zhangzhou.key, graph.prefs.currentCityKey.first())
        assertNull(graph.locatedCity.value)
        assertNull(controller.begin(xiamen))
        assertFalse(notice.isCompleted)
    }

    @Test fun `手动重选同一个key也会使旧定位失效且新定位仍可切城`() = runBlocking {
        val notice = nextChange()
        val old = checkNotNull(controller.begin(xiamen))
        controller.select(xiamen)

        assertFalse(controller.apply(old, quanzhou))
        assertEquals(xiamen.key, graph.prefs.currentCityKey.first())
        assertNull(graph.locatedCity.value)
        assertFalse(notice.isCompleted)

        val fresh = checkNotNull(controller.begin(xiamen))
        assertNotEquals(old.revision, fresh.revision)
        assertTrue(controller.apply(fresh, quanzhou))
        assertEquals(xiamen, withTimeout(5_000) { notice.await() }.previous)
    }

    @Test fun `撤销恢复原城且五分钟内不再自动切回到撤销的城市`() = runBlocking {
        val notice = nextChange()
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))
        val change = withTimeout(5_000) { notice.await() }

        now = TimeUnit.MINUTES.toNanos(4)
        assertTrue(controller.undo(change))
        assertEquals(xiamen.key, graph.prefs.currentCityKey.first())
        assertFalse("一条通知只能撤销一次", controller.undo(change))
        val afterUndo = nextChange()
        val retry = checkNotNull(controller.begin(xiamen))
        now += TimeUnit.MINUTES.toNanos(5) - 1
        assertFalse(controller.apply(retry, quanzhou))
        assertEquals(xiamen.key, graph.prefs.currentCityKey.first())
        assertFalse(afterUndo.isCompleted)

        now++
        assertTrue("恰好五分钟时解除冷却，无需真实等待", controller.apply(retry, quanzhou))
        val repeated = withTimeout(5_000) { afterUndo.await() }
        assertEquals(xiamen, repeated.previous)
        assertEquals(quanzhou, repeated.city)
        assertEquals(quanzhou.key, graph.prefs.currentCityKey.first())
    }

    @Test fun `自动切城后五分钟内不因反向定位漂移切回而超时后允许`() = runBlocking {
        val first = nextChange()
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))
        withTimeout(5_000) { first.await() }
        val reverse = nextChange()
        val check = checkNotNull(controller.begin(quanzhou))

        now = TimeUnit.MINUTES.toNanos(5) - 1
        assertFalse(controller.apply(check, xiamen))
        assertEquals(quanzhou.key, graph.prefs.currentCityKey.first())
        assertFalse(reverse.isCompleted)

        now++
        assertTrue(controller.apply(check, xiamen))
        val change = withTimeout(5_000) { reverse.await() }
        assertEquals(quanzhou, change.previous)
        assertEquals(xiamen, change.city)
    }

    @Test fun `用户手选清除自动切城防抖且允许紧接着的下一次定位`() = runBlocking {
        val first = nextChange()
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))
        withTimeout(5_000) { first.await() }
        now = 1

        controller.select(xiamen)
        val next = nextChange()
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))

        assertEquals(quanzhou.key, graph.prefs.currentCityKey.first())
        assertEquals(xiamen, withTimeout(5_000) { next.await() }.previous)
    }

    @Test fun `旧撤销不能覆盖后续手动选择的其他城市`() = runBlocking {
        val notice = nextChange()
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))
        val change = withTimeout(5_000) { notice.await() }
        controller.select(zhangzhou)
        val unexpected = nextChange()

        assertFalse(controller.undo(change))

        assertEquals(zhangzhou.key, graph.prefs.currentCityKey.first())
        assertFalse(unexpected.isCompleted)
    }

    @Test fun `手动重选自动目标的同一个key后旧撤销也无效`() = runBlocking {
        val notice = nextChange()
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))
        val change = withTimeout(5_000) { notice.await() }
        controller.select(quanzhou)
        val unexpected = nextChange()

        assertFalse(controller.undo(change))

        assertEquals(quanzhou.key, graph.prefs.currentCityKey.first())
        assertFalse(unexpected.isCompleted)
    }

    @Test fun `直接修改prefs的其他实例也能挡住旧定位票据`() = runBlocking {
        val notice = nextChange()
        val check = checkNotNull(controller.begin(xiamen))
        Prefs(app).setCurrentCity(zhangzhou.key)

        assertFalse(controller.apply(check, quanzhou))

        assertEquals(zhangzhou.key, graph.prefs.currentCityKey.first())
        assertNull(graph.locatedCity.value)
        assertFalse(notice.isCompleted)
    }

    @Test fun `直接修改prefs后撤销的CAS不能覆盖新城市`() = runBlocking {
        val notice = nextChange()
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))
        val change = withTimeout(5_000) { notice.await() }
        Prefs(app).setCurrentCity(zhangzhou.key)

        assertFalse(controller.undo(change))

        assertEquals(zhangzhou.key, graph.prefs.currentCityKey.first())
    }

    @Test fun `城市CAS只接受当前key且变更能够跨prefs实例观察`() = runBlocking {
        val other = Prefs(app)

        assertFalse(other.compareAndSetCurrentCity(null, quanzhou.key))
        assertFalse(other.compareAndSetCurrentCity(quanzhou.key, zhangzhou.key))
        assertEquals(xiamen.key, graph.prefs.currentCityKey.first())
        assertTrue(other.compareAndSetCurrentCity(xiamen.key, quanzhou.key))
        assertEquals(quanzhou.key, graph.prefs.currentCityKey.first())
        assertFalse(graph.prefs.compareAndSetCurrentCity(xiamen.key, zhangzhou.key))
        assertEquals(quanzhou.key, other.currentCityKey.first())
        assertTrue(graph.prefs.compareAndSetCurrentCity(quanzhou.key, zhangzhou.key))
        assertEquals(zhangzhou.key, other.currentCityKey.first())
    }

    @Test fun `CAS已存后取消任务仍提交提示票据与冷却并能够撤销`() = runBlocking {
        val check = checkNotNull(controller.begin(xiamen))
        val notice = nextChange()
        val dispatcher = QueuedDispatcher()
        val applying = scope.launch(dispatcher) { controller.apply(check, quanzhou) }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var cancelledAfterCommit = false

        try {
            while (!applying.isCompleted) {
                val resume = dispatcher.next(deadline)
                try {
                    // 先取出但不执行返程任务：偏好已存、提交协程尚未恢复，精确卡住取消窗口。
                    if (!cancelledAfterCommit && graph.prefs.currentCityKey.first() == quanzhou.key) {
                        assertNull("取消时提交协程还未发布提示", controller.pendingNotice.value)
                        applying.cancel()
                        cancelledAfterCommit = true
                    }
                } finally {
                    // 即使断言失败也不能丢掉已取出的任务，否则不可取消提交会一直持锁。
                    resume.run()
                }
            }
        } finally {
            applying.cancel()
            val cleanupDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!applying.isCompleted) dispatcher.next(cleanupDeadline).run()
        }

        assertTrue("必须确实在 CAS 已存而提交协程未恢复时取消", cancelledAfterCommit)
        assertTrue(applying.isCancelled)
        assertEquals(quanzhou.key, graph.prefs.currentCityKey.first())
        val change = checkNotNull(controller.pendingNotice.value)
        assertSame(change, withTimeout(5_000) { notice.await() })
        assertEquals(check.revision + 1, change.revision)
        assertEquals(xiamen, change.previous)
        assertEquals(quanzhou, change.city)
        val current = checkNotNull(controller.begin(quanzhou))
        assertEquals(change.revision, current.revision)
        assertEquals(quanzhou.key, current.savedKey)

        now = TimeUnit.MINUTES.toNanos(5) - 1
        assertFalse("被取消的提交仍建立完整的五分钟冷却", controller.apply(current, xiamen))
        assertSame(change, controller.pendingNotice.value)
        assertEquals(quanzhou.key, graph.prefs.currentCityKey.first())

        assertTrue("取消任务不能丢失撤销能力", controller.undo(change))
        assertEquals(xiamen.key, graph.prefs.currentCityKey.first())
        assertNull(controller.pendingNotice.value)
        assertEquals(change.revision + 1, checkNotNull(controller.begin(xiamen)).revision)
    }

    @Test fun `手选同key清除待提示且旧提示关闭不能抹掉新提示`() = runBlocking {
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))
        val old = checkNotNull(controller.pendingNotice.value)

        controller.select(quanzhou)

        assertEquals(quanzhou.key, graph.prefs.currentCityKey.first())
        assertNull("即使城市 key 不变也必须撤回原提示", controller.pendingNotice.value)
        assertFalse("手选同 key 也使原撤销票据失效", controller.undo(old))
        assertTrue(controller.apply(checkNotNull(controller.begin(quanzhou)), xiamen))
        val fresh = checkNotNull(controller.pendingNotice.value)
        assertNotSame(old, fresh)
        assertTrue(fresh.revision > old.revision)

        controller.dismissNotice(old)

        assertSame(fresh, controller.pendingNotice.value)
        assertEquals(xiamen.key, graph.prefs.currentCityKey.first())
    }

    @Test fun `单调时钟推进后的新提示不受旧提示延迟关闭影响`() = runBlocking {
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))
        val first = checkNotNull(controller.pendingNotice.value)
        controller.dismissNotice(first)
        assertNull(controller.pendingNotice.value)

        now += TimeUnit.MINUTES.toNanos(5)
        assertTrue(controller.apply(checkNotNull(controller.begin(quanzhou)), xiamen))
        val second = checkNotNull(controller.pendingNotice.value)
        assertTrue(second.revision > first.revision)
        controller.dismissNotice(first)
        assertSame(second, controller.pendingNotice.value)

        now += TimeUnit.MINUTES.toNanos(5)
        assertTrue(controller.apply(checkNotNull(controller.begin(xiamen)), quanzhou))
        val third = checkNotNull(controller.pendingNotice.value)
        assertTrue(third.revision > second.revision)
        assertEquals(first.city, third.city)

        controller.dismissNotice(first)
        controller.dismissNotice(second)

        assertSame("同一目标城市的新提示也不能被旧回调清掉", third, controller.pendingNotice.value)
        controller.dismissNotice(third)
        assertNull("当前提示自身的关闭仍然有效", controller.pendingNotice.value)
        assertEquals(quanzhou.key, graph.prefs.currentCityKey.first())
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = LinkedBlockingQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.add(block) }
        fun next(deadline: Long): Runnable =
            queue.poll((deadline - System.nanoTime()).coerceAtLeast(0L), TimeUnit.NANOSECONDS)
                ?: throw AssertionError("等待提交协程的排队任务超时")
    }

    private fun nextChange(): Deferred<AutomaticCityChange> =
        scope.async(start = CoroutineStart.UNDISPATCHED) { controller.changes.first() }
}
