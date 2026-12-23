package io.github.artcraftandroid.capcraft.engine

import android.content.Context
import java.io.File
import org.json.JSONObject

/** Snapshot of an in-flight export persisted so interrupted exports can be recovered or cleaned up. */
data class PendingExport(
    val projectPath: String,
    val outputPath: String,
    val resolution: Int,
    val fps: Int,
    val bitrateKbps: Int,
    val hevc: Boolean,
    val startedAtMs: Long,
)

/** Persists pending export state and cleans up orphaned partial MP4 files on crash/cancel. */
object ExportRecovery {
    private const val FILE_NAME = "pending-export.json"

    private fun marker(context: Context) = File(context.filesDir, FILE_NAME)

    fun recordStart(context: Context, job: PendingExport) {
        runCatching {
            val json = JSONObject()
                .put("projectPath", job.projectPath)
                .put("outputPath", job.outputPath)
                .put("resolution", job.resolution)
                .put("fps", job.fps)
                .put("bitrateKbps", job.bitrateKbps)
                .put("hevc", job.hevc)
                .put("startedAtMs", job.startedAtMs)
            marker(context).writeText(json.toString())
        }
    }

    fun clear(context: Context) {
        runCatching { marker(context).delete() }
    }

    fun readPending(context: Context): PendingExport? = runCatching {
        val f = marker(context)
        if (!f.isFile) return null
        val j = JSONObject(f.readText())
        PendingExport(
            projectPath = j.optString("projectPath"),
            outputPath = j.optString("outputPath"),
            resolution = j.optInt("resolution", 1080),
            fps = j.optInt("fps", 30),
            bitrateKbps = j.optInt("bitrateKbps", 0),
            hevc = j.optBoolean("hevc", false),
            startedAtMs = j.optLong("startedAtMs", 0L),
        )
    }.getOrNull()

    fun cleanupPartialFile(context: Context, path: String? = null) {
        runCatching {
            val target = path ?: readPending(context)?.outputPath
            if (!target.isNullOrBlank()) {
                val f = File(target)
                if (f.isFile) f.delete()
            }
            clear(context)
        }
    }
}
