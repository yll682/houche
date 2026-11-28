package com.yll682.houche.data

import com.yll682.houche.core.City
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class CityCheck internal constructor(val revision: Long, val savedKey: String?, val city: City)
class AutomaticCityChange internal constructor(val revision: Long, val previous: City, val city: City)

/** 进程内串行处理选城；页面换城重建后，撤销和防抖仍有效。 */
class AutoCityController(
    private val prefs: Prefs,
    private val setLocatedCity: (City) -> Unit,
    private val nanoTime: () -> Long = System::nanoTime
) {
    private val mutex = Mutex()
    private var revision = 0L
    private var changedAt: Long? = null
    private val notices = MutableSharedFlow<AutomaticCityChange>(extraBufferCapacity = 1)
    val changes = notices.asSharedFlow()
    private val notice = MutableStateFlow<AutomaticCityChange?>(null)
    val pendingNotice = notice.asStateFlow()

    suspend fun begin(city: City): CityCheck? = mutex.withLock {
        val saved = prefs.currentCityKey.first()
        if (saved != null && saved != city.key) null else CityCheck(revision, saved, city)
    }

    suspend fun apply(check: CityCheck, city: City): Boolean = mutex.withLock {
        if (check.revision != revision || prefs.currentCityKey.first() != check.savedKey) return@withLock false
        setLocatedCity(city)
        if (city.key == check.city.key) return@withLock false
        // 自动切换或撤销后的五分钟内不再自动切城，防止边界漂移和撤销后立即切回。
        if (changedAt?.let { nanoTime() - it < 5 * 60_000_000_000L } == true) return@withLock false
        // 仅本地提交不可中断，避免偏好已经写入却丢失提示、撤销票据或冷却。
        withContext(NonCancellable) {
            if (!prefs.compareAndSetCurrentCity(check.savedKey, city.key)) return@withContext false
            changedAt = nanoTime()
            val change = AutomaticCityChange(++revision, check.city, city)
            notice.value = change
            notices.tryEmit(change)
            true
        }
    }

    suspend fun select(city: City) = mutex.withLock {
        // 即使手动重选同一城市，也使正在等待定位的旧任务失效。
        withContext(NonCancellable) {
            revision++
            changedAt = null
            notice.value = null
            prefs.setCurrentCity(city.key)
        }
    }

    suspend fun undo(change: AutomaticCityChange): Boolean = mutex.withLock {
        withContext(NonCancellable) {
            if (change.revision != revision || !prefs.compareAndSetCurrentCity(change.city.key, change.previous.key))
                return@withContext false
            revision++
            changedAt = nanoTime()
            notice.value = null
            true
        }
    }

    suspend fun dismissNotice(change: AutomaticCityChange) = mutex.withLock {
        if (notice.value === change) notice.value = null
    }
}
