package io.blackbox.srt.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.ceil

/**
 * Renders HUD overlay lines into a reusable RGBA [Bitmap] on demand (throttled to ~2 Hz
 * or whenever text changes) so the GL thread only uploads textures when dirty.
 */
class WatermarkBitmapRenderer(
    private val minRefreshIntervalMs: Long = 500L,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private val providers = CopyOnWriteArrayList<OverlayDataProvider>()

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
        typeface = Typeface.MONOSPACE
        isSubpixelText = true
        setShadowLayer(2f, 1f, 1f, Color.BLACK)
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 12, 14, 18)
        style = Paint.Style.FILL
    }

    private var cachedBitmap: Bitmap? = null
    private var cachedCanvas: Canvas? = null
    private var lastText: String = ""
    private var lastRenderMs: Long = 0L

    @Volatile
    var version: Long = 0L
        private set

    fun setProviders(newProviders: List<OverlayDataProvider>) {
        providers.clear()
        providers.addAll(newProviders)
        lastRenderMs = 0L
    }

    /**
     * Returns the current watermark bitmap and its monotonic [version].
     * Re-renders at most once per [minRefreshIntervalMs] unless forced.
     */
    @Synchronized
    fun acquireBitmap(force: Boolean = false): Pair<Bitmap?, Long> {
        val t = nowMs()
        if (!force && cachedBitmap != null && (t - lastRenderMs) < minRefreshIntervalMs) {
            return cachedBitmap to version
        }

        val lines = providers.mapNotNull { it.currentLine()?.takeIf { line -> line.isNotBlank() } }
        if (lines.isEmpty()) {
            return null to version
        }

        val joined = lines.joinToString("\n")
        if (!force && joined == lastText && cachedBitmap != null) {
            lastRenderMs = t
            return cachedBitmap to version
        }

        lastText = joined
        lastRenderMs = t

        val padX = 14f
        val padY = 10f
        val lineGap = 6f
        val fm = textPaint.fontMetrics
        val lineHeight = ceil((fm.descent - fm.ascent).toDouble()).toFloat()
        val maxWidth = lines.maxOf { textPaint.measureText(it) }

        val targetW = ceil((maxWidth + padX * 2).toDouble()).toInt().coerceAtLeast(16)
        val targetH = ceil((lines.size * lineHeight + (lines.size - 1) * lineGap + padY * 2).toDouble())
            .toInt()
            .coerceAtLeast(16)

        val bmp = cachedBitmap?.takeIf { it.width == targetW && it.height == targetH }
            ?: run {
                cachedBitmap?.recycle()
                Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).also {
                    cachedBitmap = it
                    cachedCanvas = Canvas(it)
                }
            }

        val canvas = cachedCanvas ?: Canvas(bmp).also { cachedCanvas = it }
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        canvas.drawRoundRect(
            RectF(0f, 0f, targetW.toFloat(), targetH.toFloat()),
            8f,
            8f,
            bgPaint
        )

        var baselineY = padY - fm.ascent
        for (line in lines) {
            canvas.drawText(line, padX, baselineY, textPaint)
            baselineY += lineHeight + lineGap
        }

        version++
        return bmp to version
    }

    @Synchronized
    fun release() {
        cachedBitmap?.recycle()
        cachedBitmap = null
        cachedCanvas = null
        lastText = ""
    }
}
