package io.github.artcraftandroid.capcraft.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import io.github.artcraftandroid.capcraft.core.filmstrip
import io.github.artcraftandroid.capcraft.core.still
import io.github.artcraftandroid.capcraft.core.waveform
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.toBitmap
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The timeline's pictures and waveforms with two-tier caching (RAM-aware memory LRU + bounded disk
 * cache under `cacheDir/thumbs/`). A miss starts background work and returns null; [version] changes
 * when anything arrives so the timeline redraws.
 */
object Thumbs {
    val version = mutableIntStateOf(0)
    private val scope = CoroutineScope(SupervisorJob() + Threads.thumbnails)
    private const val MAX_DISK_BYTES = 128L * 1024 * 1024

    @Volatile
    private var diskDir: File? = null

    private var strips = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val waves = LruCache<String, FloatArray>(256)
    private val pending = ConcurrentHashMap.newKeySet<String>()

    /** Configures disk cache folder and memory budget according to detected device RAM. */
    fun configure(cacheDir: File, maxMemoryBytes: Int) {
        diskDir = File(cacheDir, "thumbs").apply { mkdirs() }
        val safeMax = maxMemoryBytes.coerceIn(16 * 1024 * 1024, 64 * 1024 * 1024)
        strips.resize(safeMax)
    }

    /** Trims memory caches under pressure (`0.0f` clears everything in memory). */
    fun trim(keepFraction: Float) {
        val f = keepFraction.coerceIn(0f, 1f)
        if (f <= 0f) {
            strips.evictAll()
            waves.evictAll()
        } else {
            strips.trimToSize((strips.maxSize() * f).toInt().coerceAtLeast(4 * 1024 * 1024))
        }
    }

    /** Returns bytes currently occupied by the thumbnail disk cache. */
    fun diskCacheBytes(context: Context): Long {
        val dir = diskDir ?: File(context.cacheDir, "thumbs")
        if (!dir.isDirectory) return 0L
        return dir.listFiles().orEmpty().sumOf { if (it.isFile) it.length() else 0L }
    }

    /** Clears thumbnail disk cache and returns bytes freed. */
    fun clearDiskCache(context: Context): Long {
        val dir = diskDir ?: File(context.cacheDir, "thumbs")
        val freed = diskCacheBytes(context)
        if (dir.isDirectory) dir.listFiles().orEmpty().forEach { it.delete() }
        return freed
    }

    private fun diskFile(key: String): File? {
        val dir = diskDir ?: return null
        val digest = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$hex.jpg")
    }

    private fun readDisk(key: String): Bitmap? = runCatching {
        val f = diskFile(key) ?: return null
        if (!f.isFile || f.length() == 0L) return null
        BitmapFactory.decodeFile(f.absolutePath)
    }.getOrNull()

    private fun writeDisk(key: String, bitmap: Bitmap) {
        runCatching {
            val dir = diskDir ?: return
            val f = diskFile(key) ?: return
            val tmp = File(dir, "${f.name}.part")
            tmp.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out) }
            tmp.renameTo(f)
            // Enforce disk cap lazily by removing oldest files when over budget.
            val files = dir.listFiles { file -> file.isFile }.orEmpty()
            var total = files.sumOf { it.length() }
            if (total > MAX_DISK_BYTES) {
                for (old in files.sortedBy { it.lastModified() }) {
                    if (total <= MAX_DISK_BYTES * 3 / 4) break
                    val len = old.length()
                    if (old.delete()) total -= len
                }
            }
        }
    }

    /** A strip of [count] frames of [path] between two source times, [height] pixels tall. */
    fun strip(path: String, fromUs: Long, toUs: Long, count: Int, height: Int): Bitmap? {
        val key = "s|$path|$fromUs|$toUs|$count|$height"
        strips.get(key)?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                val loaded = readDisk(key) ?: runCatching {
                    filmstrip(path, fromUs, toUs, count.toUInt(), height.toUInt()).toBitmap()
                }.getOrNull()?.also { writeDisk(key, it) }
                loaded?.let { strips.put(key, it) }
                pending.remove(key)
                version.intValue++
            }
        }
        return null
    }

    /** A still (a photo, or a frame of a video at [atUs]) [width] pixels across. */
    fun still(path: String, atUs: Long, width: Int): Bitmap? {
        val key = "p|$path|$atUs|$width"
        strips.get(key)?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                val loaded = readDisk(key) ?: runCatching {
                    still(path, atUs, width.toUInt()).toBitmap()
                }.getOrNull()?.also { writeDisk(key, it) }
                loaded?.let { strips.put(key, it) }
                pending.remove(key)
                version.intValue++
            }
        }
        return null
    }

    /** [buckets] peaks of [path] between two source times, 0..1. */
    fun wave(path: String, project: String, fromUs: Long, toUs: Long, buckets: Int): FloatArray? {
        val key = "w|$path|$fromUs|$toUs|$buckets"
        waves.get(key)?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                runCatching { waveform(path, project, fromUs, toUs, buckets.toUInt()).toFloatArray() }
                    .getOrNull()?.let { waves.put(key, it) }
                pending.remove(key)
                version.intValue++
            }
        }
        return null
    }
}
