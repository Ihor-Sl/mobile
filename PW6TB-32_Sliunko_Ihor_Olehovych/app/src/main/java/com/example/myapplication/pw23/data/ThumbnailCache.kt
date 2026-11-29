package com.example.myapplication.pw23.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

data class CacheStats(val memoryHits: Int = 0, val diskHits: Int = 0, val misses: Int = 0, val memoryBytes: Int = 0, val memoryItems: Int = 0) {
    val requests: Int get() = memoryHits + diskHits + misses
    val hitRate: Double get() = if (requests == 0) 0.0 else (memoryHits + diskHits) * 100.0 / requests
}

/**
 * Дворівневий кеш мініатюр:
 * 1) пам'ять — LruCache на 1/8 доступної купи, розмір рахується в байтах бітмапів;
 * 2) диск — JPEG-мініатюри в cacheDir (система може очистити їх за нестачі місця).
 * Одночасні запити однієї мініатюри об'єднуються в одне декодування (inFlight).
 */
class ThumbnailCache(
    private val diskDir: File,
    memoryBytes: Int = (Runtime.getRuntime().maxMemory() / 8).toInt(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val memory = object : LruCache<String, Bitmap>(memoryBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val inFlight = ConcurrentHashMap<String, Deferred<Bitmap?>>()
    private val _stats = MutableStateFlow(CacheStats())
    val stats: StateFlow<CacheStats> = _stats.asStateFlow()

    /** Миттєва перевірка кешу в пам'яті — без перемикання потоку, щоб не блимала сітка при прокручуванні. */
    fun peek(key: String): Bitmap? = memory.get(key)?.also { count { s -> s.copy(memoryHits = s.memoryHits + 1) } }

    suspend fun get(key: String, produce: suspend () -> Bitmap?): Bitmap? {
        memory.get(key)?.let { hit ->
            count { it.copy(memoryHits = it.memoryHits + 1) }
            return hit
        }
        val job = inFlight.getOrPut(key) {
            scope.async {
                val disk = File(diskDir, "$key.jpg")
                val fromDisk = if (disk.exists()) BitmapFactory.decodeFile(disk.path) else null
                val bitmap = fromDisk ?: produce()?.also { bmp ->
                    diskDir.mkdirs()
                    disk.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                }
                count { if (fromDisk != null) it.copy(diskHits = it.diskHits + 1) else it.copy(misses = it.misses + 1) }
                bitmap?.also { memory.put(key, it) }
            }
        }
        return try {
            job.await()
        } finally {
            inFlight.remove(key)
        }
    }

    /** Видалення мініатюр файлу (усіх розмірів) після видалення вкладення. */
    suspend fun evict(prefix: String) = withContext(io) {
        memory.snapshot().keys.filter { it.startsWith(prefix) }.forEach { memory.remove(it) }
        diskDir.listFiles { f -> f.name.startsWith(prefix) }?.forEach { it.delete() }
        count { it }
    }

    suspend fun clear() = withContext(io) {
        memory.evictAll()
        diskDir.deleteRecursively()
        _stats.value = CacheStats()
    }

    fun diskBytes(): Long = diskDir.listFiles()?.sumOf { it.length() } ?: 0L

    private fun count(change: (CacheStats) -> CacheStats) =
        _stats.update { change(it).copy(memoryBytes = memory.size(), memoryItems = memory.snapshot().size) }
}
