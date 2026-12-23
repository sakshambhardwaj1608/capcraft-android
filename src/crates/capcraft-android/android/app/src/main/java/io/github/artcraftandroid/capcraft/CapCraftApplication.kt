package io.github.artcraftandroid.capcraft

import android.app.Application
import android.os.SystemClock
import android.system.Os
import io.github.artcraftandroid.capcraft.core.init
import io.github.artcraftandroid.capcraft.engine.AppSettings
import io.github.artcraftandroid.capcraft.engine.DeviceCapabilities
import io.github.artcraftandroid.capcraft.engine.PerformanceMonitor
import io.github.artcraftandroid.capcraft.ui.editor.Thumbs
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class CapCraftApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The engine, started once per process on a background thread. */
    val engine: Deferred<Result<Unit>> by lazy {
        scope.async {
            runCatching {
                AppSettings.init(this@CapCraftApplication)
                io.github.artcraftandroid.capcraft.ai.AiStudioManager.init(this@CapCraftApplication)
                // Rust's temporary folder and home on Android are not the app's own: point them at
                // it before the library first reads them.
                Os.setenv("TMPDIR", cacheDir.absolutePath, true)
                Os.setenv("HOME", filesDir.absolutePath, true)
                File(cacheDir, "exports").mkdirs()
                init(filesDir.absolutePath, cacheDir.absolutePath)
                NativeContext.start(this@CapCraftApplication)
                val profile = DeviceCapabilities.detect(this@CapCraftApplication)
                Thumbs.configure(
                    cacheDir = cacheDir,
                    maxMemoryBytes = profile.recommendedThumbCacheBytes.toInt().coerceIn(16 * 1024 * 1024, 64 * 1024 * 1024),
                )
                engineLoaded = true
                startedAtMs = SystemClock.elapsedRealtime()
            }
        }
    }

    @Volatile
    private var engineLoaded = false

    @Volatile
    var startedAtMs: Long = 0L
        private set

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (engineLoaded) {
            scope.launch { PerformanceMonitor.onTrimMemory(level) }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (engineLoaded) {
            scope.launch { PerformanceMonitor.releaseHeavyMemory() }
        }
    }
}
