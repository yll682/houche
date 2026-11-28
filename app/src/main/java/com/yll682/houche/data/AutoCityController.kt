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
class CitySuggestion internal constructor(val revision: Long, val savedKey: String?, val previous: City, val city: City)
class AutomaticCityChange internal constructor(val revision: Long, val previous: City, val city: City)

/** 判城只提出建议；确认与手选串行提交，保护用户正在查看的城市。 */
class AutoCityController(
    private val prefs: Prefs,
    private val setLocatedCity: (City) -> Unit,
    private val nanoTime: () -> Long = System::nanoTime
) {
    private val mutex = Mutex()
    private var revision = 0L
    private var changedAt: Long? = null
    private var manualSelectedAt: Long? = null
    private val ignoredAt = mutableMapOf<String, Long>()
    private val suggestion = MutableStateFlow<CitySuggestion?>(null)
    val pendingSuggestion = suggestion.asStateFlow()
    // 保留已确认换城的事件与撤销票据；首页建议不经过 Bulletin。
    private val notices = MutableSharedFlow<AutomaticCityChange>(extraBufferCapacity = 1)
    val changes = notices.asSharedFlow()
    private val notice = MutableStateFlow<AutomaticCityChange?>(null)
    val pendingNotice = notice.asStateFlow()

    suspend fun begin(city: City): CityCheck? = mutex.withLock {
        val saved = prefs.currentCityKey.first()
        if (saved != null && saved != city.key) null else CityCheck(revision, saved, city)
    }

    /** 返回是否存在待确认建议；null 表示判城失败，这里始终不写当前城市。 */
    suspend fun apply(check: CityCheck, city: City?): Boolean = mutex.withLock {
        if (check.revision != revision || prefs.currentCityKey.first() != check.savedKey) return@withLock false
        if (city == null) {
            suggestion.value = null
            return@withLock false
        }
        setLocatedCity(city)
        val now = nanoTime()
        ignoredAt.entries.removeAll { now - it.value >= SUPPRESSION_NANOS }
        if (city.key == check.city.key ||
            changedAt?.let { now - it < CHANGE_COOLDOWN_NANOS } == true ||
            manualSelectedAt?.let { now - it < SUPPRESSION_NANOS } == true ||
            city.key in ignoredAt
        ) {
            suggestion.value = null
            return@withLock false
        }
        val pending = suggestion.value
        if (pending == null || pending.revision != revision || pending.savedKey != check.savedKey ||
            pending.previous.key != check.city.key || pending.city.key != city.key
        ) suggestion.value = CitySuggestion(revision, check.savedKey, check.city, city)
        true
    }

    suspend fun accept(pending: CitySuggestion): Boolean = mutex.withLock {
        if (suggestion.value !== pending || pending.revision != revision) return@withLock false
        // 仅用户确认后的本地提交不可中断，避免偏好已写入却丢失票据或冷却。
        withContext(NonCancellable) {
            if (!prefs.compareAndSetCurrentCity(pending.savedKey, pending.city.key)) {
                suggestion.value = null
                return@withContext false
            }
            changedAt = nanoTime()
            suggestion.value = null
            setLocatedCity(pending.city)
            val change = AutomaticCityChange(++revision, pending.previous, pending.city)
            notice.value = change
            notices.tryEmit(change)
            true
        }
    }

    suspend fun ignore(pending: CitySuggestion) = mutex.withLock {
        if (suggestion.value === pending && pending.revision == revision) {
            ignoredAt[pending.city.key] = nanoTime()
            suggestion.value = null
            // 已在途的定位不能在用户忽略后重新挂回同一条建议。
            revision++
        }
    }

    suspend fun select(city: City) = mutex.withLock {
        // 即使手动重选同一城市，也使正在等待定位的旧任务失效。
        withContext(NonCancellable) {
            revision++
            suggestion.value = null
            notice.value = null
            prefs.setCurrentCity(city.key)
            // 五分钟保护边界漂移；额外三十分钟尊重主动查看异地公交的意图。
            val now = nanoTime()
            changedAt = now
            manualSelectedAt = now
        }
    }

    suspend fun undo(change: AutomaticCityChange): Boolean = mutex.withLock {
        withContext(NonCancellable) {
            if (change.revision != revision || !prefs.compareAndSetCurrentCity(change.city.key, change.previous.key))
                return@withContext false
            revision++
            changedAt = nanoTime()
            suggestion.value = null
            notice.value = null
            true
        }
    }

    suspend fun dismissNotice(change: AutomaticCityChange) = mutex.withLock {
        if (notice.value === change) notice.value = null
    }

    private companion object {
        const val CHANGE_COOLDOWN_NANOS = 5 * 60_000_000_000L
        const val SUPPRESSION_NANOS = 30 * 60_000_000_000L
    }
}
