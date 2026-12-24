package io.github.artcraftandroid.capcraft.ui.editor.panels

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Standard mobile & creator aspect-ratio presets for Smart Reframe. */
enum class ReframePreset(
    val label: String,
    val subtitle: String,
    val ratioW: Int,
    val ratioH: Int,
) {
    PORTRAIT_9_16("9:16", "Reels / Shorts", 9, 16),
    LANDSCAPE_16_9("16:9", "YouTube / Wide", 16, 9),
    SQUARE_1_1("1:1", "Feed Square", 1, 1),
    PORTRAIT_4_5("4:5", "IG Portrait", 4, 5),
    PORTRAIT_3_4("3:4", "Classic Vertical", 3, 4),
    CLASSIC_4_3("4:3", "Standard", 4, 3),
    CINEMA_21_9("21:9", "Ultrawide", 21, 9),
}

/** How clips that do not match the canvas ratio are framed. */
enum class FramingMode(val label: String) {
    FILL("Fill / Crop"),
    FIT_BLUR("Fit + Blur BG"),
    FIT_BLACK("Fit + Black"),
}

/** Manual anchor bias inside a filled/cropped frame. */
enum class FocusPreset(val label: String) {
    CENTER("Center"),
    UPPER("Upper"),
    LOWER("Lower"),
    LEFT("Left"),
    RIGHT("Right"),
}

/** Safe-area guide fractions (0..1) inside the preview rectangle. */
data class SafeAreaMargins(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val label: String,
)

/** Computed clip transform + background choice for Smart Reframe. */
data class ReframePlan(
    val scale: Double,
    val offsetX: Double,
    val offsetY: Double,
    val backgroundKind: String, // "blur" or "none"
    val blurLevel: Int,         // 1..4
)

/**
 * Pure-Kotlin geometry & framing solver for Phase G Smart Reframe.
 * No Android framework imports so it is directly unit-testable on the JVM.
 */
object SmartReframeLogic {
    const val MIN_CANVAS_DIM = 320
    const val MAX_CANVAS_DIM = 4096

    /** Computes an even-dimension canvas with short side 1080 matching `PanelHost.frameFor`. */
    fun canvasForRatio(ratioW: Int, ratioH: Int): Pair<Int, Int> {
        val w = ratioW.coerceAtLeast(1)
        val h = ratioH.coerceAtLeast(1)
        return if (w >= h) {
            val fw = ((1080.0 * w / h).roundToInt() / 2 * 2)
            clampEvenDimensions(fw, 1080)
        } else {
            val fh = ((1080.0 * h / w).roundToInt() / 2 * 2)
            clampEvenDimensions(1080, fh)
        }
    }

    /** Clamps custom canvas dimensions to safe mobile bounds (320..4096) and enforces even pixels. */
    fun clampEvenDimensions(rawW: Int, rawH: Int): Pair<Int, Int> {
        val w = (rawW.coerceIn(MIN_CANVAS_DIM, MAX_CANVAS_DIM) / 2) * 2
        val h = (rawH.coerceIn(MIN_CANVAS_DIM, MAX_CANVAS_DIM) / 2) * 2
        return w to h
    }

    /** Cover scale multiplier relative to the engine's default `scale = 1.0` fit-inside transform. */
    fun coverScaleFor(mediaW: Int, mediaH: Int, canvasW: Int, canvasH: Int): Double {
        if (mediaW <= 0 || mediaH <= 0 || canvasW <= 0 || canvasH <= 0) return 1.0
        val mediaAspect = mediaW.toDouble() / mediaH.toDouble()
        val canvasAspect = canvasW.toDouble() / canvasH.toDouble()
        val raw = max(canvasAspect / mediaAspect, mediaAspect / canvasAspect)
        return raw.coerceIn(1.0, 4.0)
    }

    /** Computes safe pan limits (in normalized canvas width/height fractions) that avoid exposing empty bars. */
    fun maxPanOffsets(
        mediaW: Int,
        mediaH: Int,
        canvasW: Int,
        canvasH: Int,
        scale: Double,
    ): Pair<Double, Double> {
        if (mediaW <= 0 || mediaH <= 0 || canvasW <= 0 || canvasH <= 0) return 0.0 to 0.0
        val mediaAspect = mediaW.toDouble() / mediaH.toDouble()
        val canvasAspect = canvasW.toDouble() / canvasH.toDouble()
        val baseW = if (mediaAspect >= canvasAspect) 1.0 else mediaAspect / canvasAspect
        val baseH = if (mediaAspect >= canvasAspect) canvasAspect / mediaAspect else 1.0
        val effW = baseW * scale
        val effH = baseH * scale
        return max(0.0, (effW - 1.0) / 2.0) to max(0.0, (effH - 1.0) / 2.0)
    }

    /** Computes exact clip transform + background choice for a target canvas and framing mode. */
    fun computePlan(
        mediaW: Int,
        mediaH: Int,
        canvasW: Int,
        canvasH: Int,
        mode: FramingMode,
        focus: FocusPreset = FocusPreset.CENTER,
        userZoom: Double = 1.0,
        manualOffsetX: Double = 0.0,
        manualOffsetY: Double = 0.0,
        blurLevel: Int = 2,
    ): ReframePlan {
        val safeBlur = blurLevel.coerceIn(1, 4)
        return when (mode) {
            FramingMode.FIT_BLUR -> ReframePlan(
                scale = userZoom.coerceIn(0.5, 4.0),
                offsetX = manualOffsetX.coerceIn(-0.4, 0.4),
                offsetY = manualOffsetY.coerceIn(-0.4, 0.4),
                backgroundKind = "blur",
                blurLevel = safeBlur,
            )
            FramingMode.FIT_BLACK -> ReframePlan(
                scale = userZoom.coerceIn(0.5, 4.0),
                offsetX = manualOffsetX.coerceIn(-0.4, 0.4),
                offsetY = manualOffsetY.coerceIn(-0.4, 0.4),
                backgroundKind = "none",
                blurLevel = safeBlur,
            )
            FramingMode.FILL -> {
                val cover = coverScaleFor(mediaW, mediaH, canvasW, canvasH)
                val targetScale = (cover * userZoom.coerceIn(1.0, 2.5)).coerceIn(1.0, 4.0)
                val (maxX, maxY) = maxPanOffsets(mediaW, mediaH, canvasW, canvasH, targetScale)
                // Positive offsetX shifts the media right so the viewer sees more of the LEFT side of the media.
                val (fx, fy) = when (focus) {
                    FocusPreset.CENTER -> 0.0 to 0.0
                    FocusPreset.LEFT -> maxX * 0.85 to 0.0
                    FocusPreset.RIGHT -> -maxX * 0.85 to 0.0
                    FocusPreset.UPPER -> 0.0 to maxY * 0.65
                    FocusPreset.LOWER -> 0.0 to -maxY * 0.65
                }
                val finalX = (fx + manualOffsetX).coerceIn(-maxX, maxX)
                val finalY = (fy + manualOffsetY).coerceIn(-maxY, maxY)
                ReframePlan(
                    scale = round3(targetScale),
                    offsetX = round3(finalX),
                    offsetY = round3(finalY),
                    backgroundKind = "none",
                    blurLevel = safeBlur,
                )
            }
        }
    }

    /** Returns safe-area margins for social/video overlays matching the canvas aspect ratio. */
    fun safeAreaFor(canvasW: Int, canvasH: Int): SafeAreaMargins {
        val aspect = canvasW.toFloat() / canvasH.coerceAtLeast(1).toFloat()
        return when {
            aspect <= 0.62f -> SafeAreaMargins(0.06f, 0.14f, 0.16f, 0.22f, "Reels / Shorts UI safe zone")
            aspect <= 0.85f -> SafeAreaMargins(0.06f, 0.08f, 0.06f, 0.12f, "Portrait feed safe zone")
            aspect <= 1.15f -> SafeAreaMargins(0.06f, 0.06f, 0.06f, 0.08f, "Square safe zone")
            else -> SafeAreaMargins(0.05f, 0.05f, 0.05f, 0.08f, "Broadcast title-safe (90%)")
        }
    }

    /** Returns the background JSON string understood by `MobileSession.setBackground` / `setClipBackground`. */
    fun backgroundJson(kind: String, blurLevel: Int): String =
        if (kind == "blur") {
            """{"kind":"blur","level":${blurLevel.coerceIn(1, 4)}}"""
        } else {
            """{"kind":"none"}"""
        }

    /** Finds the matching preset index for the active canvas, or -1 for custom ratios. */
    fun matchingPresetIndex(canvasW: Int, canvasH: Int): Int =
        ReframePreset.entries.indexOfFirst { preset ->
            preset.ratioW * canvasH == preset.ratioH * canvasW
        }

    private fun round3(v: Double): Double = (min(100.0, max(-100.0, v)) * 1000.0).roundToInt() / 1000.0
}
