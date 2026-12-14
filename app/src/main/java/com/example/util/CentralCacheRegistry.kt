package com.example.util

import android.content.ComponentCallbacks2
import android.util.LruCache
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Bounded LRU cache with per-entry TTL expiration and memory-pressure trimming.
 * Replaces unbounded ConcurrentHashMap caches across network scrapers and UI analyzers (AUD-007).
 */
class BoundedTtlCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMs: Long = 10L * 60L * 1000L,
    registerGlobally: Boolean = true
) : CentralCacheRegistry.Trimmable {

    private data class Entry<V>(
        val value: V,
        val storedAtMs: Long
    )

    private val lru = LruCache<K, Entry<V>>(maxEntries.coerceAtLeast(1))

    init {
        if (registerGlobally) {
            CentralCacheRegistry.register(this)
        }
    }

    fun get(key: K): V? {
        val entry = lru.get(key) ?: return null
        if (ttlMs > 0L && (System.currentTimeMillis() - entry.storedAtMs) > ttlMs) {
            lru.remove(key)
            return null
        }
        return entry.value
    }

    fun put(key: K, value: V) {
        lru.put(key, Entry(value, System.currentTimeMillis()))
    }

    fun remove(key: K): V? = lru.remove(key)?.value

    fun size(): Int = lru.size()

    fun clear() {
        lru.evictAll()
    }

    override fun onTrimRatio(keepRatio: Float) {
        val clamped = keepRatio.coerceIn(0f, 1f)
        if (clamped <= 0f) {
            lru.evictAll()
        } else {
            val targetSize = (lru.size() * clamped).toInt().coerceAtLeast(0)
            lru.trimToSize(targetSize)
        }
    }
}

/**
 * Process-wide registry connecting all in-memory caches to Application.onTrimMemory / onLowMemory.
 */
object CentralCacheRegistry {

    fun interface Trimmable {
        fun onTrimRatio(keepRatio: Float)
    }

    private val trimmables = CopyOnWriteArrayList<Trimmable>()

    fun register(trimmable: Trimmable) {
        if (!trimmables.contains(trimmable)) {
            trimmables.add(trimmable)
        }
    }

    fun registerClearable(onClear: () -> Unit) {
        register { ratio ->
            if (ratio <= 0.25f) {
                runCatching { onClear() }
            }
        }
    }

    fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        val keepRatio = when {
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> 0f
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> 0.20f
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> 0.50f
            else -> return
        }
        for (item in trimmables) {
            runCatching { item.onTrimRatio(keepRatio) }
        }
    }

    fun clearAll() {
        for (item in trimmables) {
            runCatching { item.onTrimRatio(0f) }
        }
    }
}
