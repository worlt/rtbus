package com.trackr.core.network.remote.common

import com.trackr.core.domain.platform.MonotonicClock
import com.trackr.core.domain.platform.ProcessMonotonicClock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

class SingleFlightCache<K : Any, V : Any>(
    private val ttlMillis: Long,
    private val maxEntries: Int = 64,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: MonotonicClock = ProcessMonotonicClock
) {

    private class Flight<V>(val deferred: Deferred<V>) {
        /** 当前等待者数量，受 [lock] 保护 */
        var waiters: Int = 0
    }

    private class Entry<V>(val value: V, val atMillis: Long)

    private val lock = SynchronizedObject()
    private val inFlight = HashMap<K, Flight<V>>()

    /** 插入顺序 = 最近使用顺序（最旧的在前），受 [lock] 保护 */
    private val cache = LinkedHashMap<K, Entry<V>>()

    /**
     * 读取未过期的缓存值，不触发请求
     */
    fun getCached(key: K): V? = synchronized(lock) { freshLocked(key) }

    /**
     * 移除指定 key 的缓存（不影响正在进行的请求）
     */
    fun invalidate(key: K) {
        synchronized(lock) { cache.remove(key) }
    }

    /**
     * 清空缓存（不影响正在进行的请求）
     */
    fun clear() {
        synchronized(lock) { cache.clear() }
    }

    /**
     * 当前正在进行中的请求数（测试用）
     */
    val inFlightCount: Int
        get() = synchronized(lock) { inFlight.size }

    /**
     * 命中未过期缓存直接返回；否则加入同 key 的进行中请求，或发起新请求。
     */
    suspend fun get(key: K, loader: suspend () -> V): V {
        val flight: Flight<V> = synchronized(lock) {
            freshLocked(key)?.let { return it }
            val existing = inFlight[key]
            val target = if (existing != null) {
                existing
            } else {
                val deferred = scope.async(start = CoroutineStart.LAZY) {
                    val value = loader()
                    if (ttlMillis > 0) {
                        synchronized(lock) { putLocked(key, Entry(value, clock.elapsedMillis())) }
                    }
                    value
                }
                val created = Flight(deferred)
                inFlight[key] = created
                deferred.invokeOnCompletion {
                    synchronized(lock) {
                        if (inFlight[key] === created) inFlight.remove(key)
                    }
                }
                created
            }
            target.waiters++
            target
        }
        flight.deferred.start()
        try {
            return flight.deferred.await()
        } finally {
            synchronized(lock) {
                flight.waiters--
                if (flight.waiters <= 0 && !flight.deferred.isCompleted) {
                    // 所有等待者都已离开：撤销进行中请求，后续调用重新发起
                    if (inFlight[key] === flight) inFlight.remove(key)
                    flight.deferred.cancel()
                }
            }
        }
    }

    private fun putLocked(key: K, entry: Entry<V>) {
        cache.remove(key)
        cache[key] = entry
        while (cache.size > maxEntries) {
            val eldest = cache.keys.iterator().next()
            cache.remove(eldest)
        }
    }

    private fun freshLocked(key: K): V? {
        if (ttlMillis <= 0) return null
        val entry = cache[key] ?: return null
        if (clock.elapsedMillis() - entry.atMillis < ttlMillis) {
            // 命中即「最近使用」：挪到末尾
            cache.remove(key)
            cache[key] = entry
            return entry.value
        }
        cache.remove(key)
        return null
    }
}
