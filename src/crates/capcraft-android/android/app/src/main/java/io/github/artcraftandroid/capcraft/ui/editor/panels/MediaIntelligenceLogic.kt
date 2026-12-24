package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** Raw downsampled ARGB image buffer (pure Kotlin so unit tests run offline on JVM). */
class SampleFrame(
    val width: Int,
    val height: Int,
    val argb: IntArray,
)

/** Real local on-device analysis metrics computed for one clip (zero cloud upload). */
data class ClipMediaAnalysis(
    val clipId: String,
    val name: String,
    val kind: String,
    val startUs: Long,
    val durationUs: Long,
    val audible: Boolean,
    val width: Int,
    val height: Int,
    val orientation: String,
    val brightnessScore: Int,
    val exposureLabel: String,
    val sharpnessScore: Int,
    val sharpnessLabel: String,
    val contrastScore: Int,
    val tempLabel: String,
    val motionScore: Int,
    val motionLabel: String,
    val dHash: Long,
    val qualityScore: Int,
    val duplicateGroupId: Int = -1,
    val isBestInGroup: Boolean = true,
) {
    val isBlurry: Boolean get() = sharpnessScore < 32
    val isDark: Boolean get() = brightnessScore < 28
    val isBright: Boolean get() = brightnessScore > 82
}

/** One cluster of visually duplicate or near-duplicate shots detected via 64-bit dHash. */
data class DuplicateCluster(
    val groupId: Int,
    val bestClipId: String,
    val clips: List<ClipMediaAnalysis>,
)

/** One tracked `(offsetX, offsetY)` waypoint extracted from clip keyframes. */
data class TrackPoint(
    val at: Double,
    val x: Double,
    val y: Double,
    val stepDelta: Double,
    val isJumpSpike: Boolean,
)

/** Confidence & stability report for an object/camera tracked clip. */
data class TrackStabilityReport(
    val points: List<TrackPoint>,
    val keyCount: Int,
    val coveragePercent: Int,
    val avgStepDelta: Double,
    val maxStepDelta: Double,
    val jumpSpikeCount: Int,
    val stabilityScore: Int,
    val verdict: String,
)

/**
 * Pure-Kotlin offline Media Intelligence & Tracking QA engine:
 * - Exposure/brightness (Rec.709 mean luma)
 * - Blur/sharpness (discrete 3×3 Laplacian variance)
 * - Contrast (luma std deviation)
 * - 64-bit perceptual difference hash (`dHash`) + Hamming duplicate clustering
 * - Head-vs-tail motion / scene-change delta (MAD)
 * - Tracking path stability, jump-spike detection, and 3-point moving-average smoothing
 */
object MediaIntelligenceLogic {
    const val DUPLICATE_HAMMING_THRESHOLD = 6
    const val TRACK_JUMP_SPIKE_THRESHOLD = 0.16

    fun analyzeClip(
        clipId: String,
        name: String,
        kind: String,
        startUs: Long,
        durationUs: Long,
        audible: Boolean,
        sourceWidth: Int,
        sourceHeight: Int,
        headFrame: SampleFrame,
        tailFrame: SampleFrame? = null,
    ): ClipMediaAnalysis {
        val w = headFrame.width.coerceAtLeast(1)
        val h = headFrame.height.coerceAtLeast(1)
        val luma = toLuma(headFrame)

        var sumL = 0.0
        var sumR = 0.0
        var sumB = 0.0
        val count = luma.size.coerceAtLeast(1)
        for (i in headFrame.argb.indices) {
            val px = headFrame.argb[i]
            sumL += luma[i]
            sumR += (px shr 16) and 0xFF
            sumB += px and 0xFF
        }
        val meanL = sumL / count
        var varSum = 0.0
        for (v in luma) {
            val d = v - meanL
            varSum += d * d
        }
        val stdL = sqrt(varSum / count)
        val brightness = (meanL / 255.0 * 100.0).toInt().coerceIn(0, 100)
        val exposureLabel = when {
            brightness < 28 -> "Dark"
            brightness > 82 -> "Overexposed"
            else -> "Balanced"
        }

        // Discrete 3x3 Laplacian variance for blur/sharpness estimation.
        val sharpScore = computeSharpnessScore(luma, w, h)
        val sharpLabel = when {
            sharpScore < 32 -> "Blurry"
            sharpScore < 58 -> "Soft"
            else -> "Sharp"
        }
        val contrastScore = (stdL / 72.0 * 100.0).toInt().coerceIn(0, 100)

        val meanR = sumR / count
        val meanB = sumB / count
        val tempLabel = when {
            meanR - meanB > 18 -> "Warm"
            meanB - meanR > 18 -> "Cool"
            else -> "Neutral"
        }

        val motionScore = if (kind == "video" && tailFrame != null && tailFrame.width == w && tailFrame.height == h) {
            val tailLuma = toLuma(tailFrame)
            var mad = 0.0
            for (i in 0 until count) mad += abs(luma[i] - tailLuma[i])
            ((mad / count) / 64.0 * 100.0).toInt().coerceIn(0, 100)
        } else {
            0
        }
        val motionLabel = when {
            kind != "video" -> "Still"
            motionScore >= 48 -> "Scene Cut"
            motionScore >= 16 -> "Motion"
            else -> "Static"
        }

        val hash = computeDHash(headFrame)
        val orientation = when {
            sourceHeight > sourceWidth -> "Portrait"
            sourceWidth > sourceHeight -> "Landscape"
            else -> "Square"
        }

        // Exposure optimality peaks around brightness=50 (distance penalty).
        val exposureBalance = (100 - abs(brightness - 50) * 1.8).coerceIn(0.0, 100.0)
        val quality = (sharpScore * 0.50 + exposureBalance * 0.30 + contrastScore * 0.20)
            .toInt()
            .coerceIn(0, 100)

        return ClipMediaAnalysis(
            clipId = clipId,
            name = name,
            kind = kind,
            startUs = startUs,
            durationUs = durationUs,
            audible = audible,
            width = sourceWidth,
            height = sourceHeight,
            orientation = orientation,
            brightnessScore = brightness,
            exposureLabel = exposureLabel,
            sharpnessScore = sharpScore,
            sharpnessLabel = sharpLabel,
            contrastScore = contrastScore,
            tempLabel = tempLabel,
            motionScore = motionScore,
            motionLabel = motionLabel,
            dHash = hash,
            qualityScore = quality,
        )
    }

    /** 64-bit perceptual difference hash (`dHash`) computed by nearest-neighbor sampling to 9×8. */
    fun computeDHash(frame: SampleFrame): Long {
        val gw = 9
        val gh = 8
        val small = DoubleArray(gw * gh)
        for (y in 0 until gh) {
            val sy = ((y + 0.5) * frame.height / gh).toInt().coerceIn(0, frame.height - 1)
            for (x in 0 until gw) {
                val sx = ((x + 0.5) * frame.width / gw).toInt().coerceIn(0, frame.width - 1)
                val px = frame.argb[sy * frame.width + sx]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                small[y * gw + x] = 0.2126 * r + 0.7152 * g + 0.0722 * b
            }
        }
        var bits = 0L
        var bitIdx = 0
        for (y in 0 until gh) {
            for (x in 0 until 8) {
                val left = small[y * gw + x]
                val right = small[y * gw + x + 1]
                if (left > right) {
                    bits = bits or (1L shl bitIdx)
                }
                bitIdx++
            }
        }
        return bits
    }

    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** Groups near-duplicate shots (Hamming <= [threshold]) and marks the best-scoring clip per cluster. */
    fun clusterDuplicates(
        items: List<ClipMediaAnalysis>,
        threshold: Int = DUPLICATE_HAMMING_THRESHOLD,
    ): Pair<List<ClipMediaAnalysis>, List<DuplicateCluster>> {
        if (items.isEmpty()) return emptyList<ClipMediaAnalysis>() to emptyList()
        val visited = BooleanArray(items.size)
        val updated = items.toMutableList()
        val clusters = mutableListOf<DuplicateCluster>()
        var nextGroup = 1

        for (i in items.indices) {
            if (visited[i]) continue
            val group = mutableListOf(i)
            visited[i] = true
            for (j in i + 1 until items.size) {
                if (!visited[j] && hammingDistance(items[i].dHash, items[j].dHash) <= threshold) {
                    visited[j] = true
                    group += j
                }
            }
            if (group.size > 1) {
                val members = group.map { items[it] }.sortedByDescending { it.qualityScore }
                val bestId = members.first().clipId
                group.forEach { idx ->
                    val cur = updated[idx]
                    updated[idx] = cur.copy(
                        duplicateGroupId = nextGroup,
                        isBestInGroup = cur.clipId == bestId,
                    )
                }
                clusters += DuplicateCluster(nextGroup, bestId, members)
                nextGroup++
            }
        }
        return updated to clusters
    }

    /** Smart search across local clip analysis metadata + quick tag tokens. */
    fun filterClips(items: List<ClipMediaAnalysis>, queryRaw: String, activeTag: String): List<ClipMediaAnalysis> {
        val q = queryRaw.trim().lowercase()
        return items.filter { item ->
            val tagOk = when (activeTag) {
                "All" -> true
                "Best Shots" -> item.qualityScore >= 65 && item.isBestInGroup
                "Blurry" -> item.isBlurry
                "Dark" -> item.isDark
                "Dynamic" -> item.motionScore >= 16
                "Portrait" -> item.orientation == "Portrait"
                "With Audio" -> item.audible
                "Duplicates" -> item.duplicateGroupId > 0
                else -> true
            }
            val queryOk = q.isEmpty() ||
                item.name.lowercase().contains(q) ||
                item.sharpnessLabel.lowercase().contains(q) ||
                item.exposureLabel.lowercase().contains(q) ||
                item.motionLabel.lowercase().contains(q) ||
                item.tempLabel.lowercase().contains(q) ||
                item.orientation.lowercase().contains(q)
            tagOk && queryOk
        }
    }

    /** Suggests top highlight shots ordered by quality + dynamic motion diversity. */
    fun bestShotPicks(items: List<ClipMediaAnalysis>, limit: Int = 5): List<ClipMediaAnalysis> =
        items.filter { it.isBestInGroup }
            .sortedByDescending { it.qualityScore + (it.motionScore * 0.25).toInt() }
            .take(limit)

    /** Builds an alternating warm/cool visual-energy ordering suggestion starting from the strongest shot. */
    fun suggestEnergyOrder(items: List<ClipMediaAnalysis>): List<ClipMediaAnalysis> {
        val pool = items.filter { it.isBestInGroup }.sortedByDescending { it.qualityScore }.toMutableList()
        if (pool.size <= 2) return pool
        val result = mutableListOf(pool.removeAt(0))
        while (pool.isNotEmpty()) {
            val prevTemp = result.last().tempLabel
            val nextIdx = pool.indexOfFirst { it.tempLabel != prevTemp }.takeIf { it >= 0 } ?: 0
            result += pool.removeAt(nextIdx)
        }
        return result
    }

    /** Analyzes a clip's tracked `(offsetX, offsetY)` keyframes for stability and sudden jump spikes. */
    fun analyzeTrackStability(clipJsonRaw: String): TrackStabilityReport {
        val keys = MotionStudioLogic.parseClipKeys(clipJsonRaw)
        val xKeys = keys.filter { it.property == "offsetX" }.associateBy { it.at }
        val yKeys = keys.filter { it.property == "offsetY" }.associateBy { it.at }
        val times = (xKeys.keys + yKeys.keys).sorted()
        if (times.isEmpty()) {
            return TrackStabilityReport(
                points = emptyList(),
                keyCount = 0,
                coveragePercent = 0,
                avgStepDelta = 0.0,
                maxStepDelta = 0.0,
                jumpSpikeCount = 0,
                stabilityScore = 0,
                verdict = "No tracking path yet",
            )
        }

        val xs = times.map { t -> xKeys[t]?.value ?: MotionStudioLogic.interpolateAt(keys, "offsetX", t, 0.0) }
        val ys = times.map { t -> yKeys[t]?.value ?: MotionStudioLogic.interpolateAt(keys, "offsetY", t, 0.0) }
        var sumDelta = 0.0
        var maxDelta = 0.0
        var spikes = 0

        val points = times.indices.map { i ->
            val d = if (i == 0) 0.0 else hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            if (i > 0) {
                sumDelta += d
                if (d > maxDelta) maxDelta = d
            }
            val spike = i > 0 && d > TRACK_JUMP_SPIKE_THRESHOLD
            if (spike) spikes++
            TrackPoint(times[i], xs[i], ys[i], d, spike)
        }

        val avgDelta = if (times.size > 1) sumDelta / (times.size - 1) else 0.0
        val coverage = ((times.last() - times.first()) * 100.0).toInt().coerceIn(0, 100)
        val penalty = spikes * 18.0 + (avgDelta * 220.0)
        val score = (100.0 - penalty).toInt().coerceIn(10, 100)
        val verdict = when {
            spikes >= 2 || score < 50 -> "Unstable — smooth or re-track"
            spikes == 1 || score < 75 -> "Fair — minor jump detected"
            else -> "Stable track"
        }
        return TrackStabilityReport(
            points = points,
            keyCount = times.size,
            coveragePercent = coverage,
            avgStepDelta = avgDelta,
            maxStepDelta = maxDelta,
            jumpSpikeCount = spikes,
            stabilityScore = score,
            verdict = verdict,
        )
    }

    /** Builds a single undoable batch smoothing interior `(offsetX, offsetY)` keyframes via 3-point moving average. */
    fun buildSmoothTrackBatchJson(clipId: String, clipJsonRaw: String): String? {
        val report = analyzeTrackStability(clipJsonRaw)
        if (report.points.size < 3) return null
        val pts = report.points
        val cmds = mutableListOf<JsonValue>()
        cmds += JsonCodec.objOf("op" to JsonCodec.str("clearClipKeys"), "clipId" to JsonCodec.str(clipId), "property" to JsonCodec.str("offsetX"))
        cmds += JsonCodec.objOf("op" to JsonCodec.str("clearClipKeys"), "clipId" to JsonCodec.str(clipId), "property" to JsonCodec.str("offsetY"))
        pts.forEachIndexed { i, p ->
            val sx = if (i == 0 || i == pts.lastIndex) p.x else (pts[i - 1].x + p.x * 2.0 + pts[i + 1].x) / 4.0
            val sy = if (i == 0 || i == pts.lastIndex) p.y else (pts[i - 1].y + p.y * 2.0 + pts[i + 1].y) / 4.0
            cmds += JsonCodec.objOf(
                "op" to JsonCodec.str("setClipKey"),
                "clipId" to JsonCodec.str(clipId),
                "property" to JsonCodec.str("offsetX"),
                "at" to JsonCodec.num(p.at),
                "value" to JsonCodec.num(sx),
                "ease" to JsonCodec.arrOf(LINEAR_EASE.map(JsonCodec::num)),
            )
            cmds += JsonCodec.objOf(
                "op" to JsonCodec.str("setClipKey"),
                "clipId" to JsonCodec.str(clipId),
                "property" to JsonCodec.str("offsetY"),
                "at" to JsonCodec.num(p.at),
                "value" to JsonCodec.num(sy),
                "ease" to JsonCodec.arrOf(LINEAR_EASE.map(JsonCodec::num)),
            )
        }
        return JsonCodec.stringify(JsonCodec.arrOf(cmds))
    }

    private fun toLuma(frame: SampleFrame): DoubleArray = DoubleArray(frame.argb.size) { i ->
        val px = frame.argb[i]
        0.2126 * ((px shr 16) and 0xFF) + 0.7152 * ((px shr 8) and 0xFF) + 0.0722 * (px and 0xFF)
    }

    private fun computeSharpnessScore(luma: DoubleArray, w: Int, h: Int): Int {
        if (w < 3 || h < 3) return 0
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val lap = 4.0 * luma[row + x] -
                    luma[row + x - 1] -
                    luma[row + x + 1] -
                    luma[row - w + x] -
                    luma[row + w + x]
                sum += lap
                sumSq += lap * lap
                n++
            }
        }
        if (n == 0) return 0
        val mean = sum / n
        val variance = (sumSq / n) - (mean * mean)
        // Map typical downsampled Laplacian variance [0..900] smoothly to [0..100].
        return (sqrt(variance.coerceAtLeast(0.0)) / 32.0 * 100.0).toInt().coerceIn(0, 100)
    }
}
