package dev.hyperears.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt

/** Draws anti-aliased iOS-style rounded battery progress rings for RemoteViews. */
internal object BatteryRingBitmapFactory {
    private const val START_ANGLE = -90f
    private const val STROKE_RATIO = 0.105f
    private const val MIN_SIZE_PX = 32
    private const val LOW_BATTERY_RED_THRESHOLD = 10
    private const val LOW_BATTERY_YELLOW_THRESHOLD = 20
    private const val CACHED_ARC_ALPHA = 175

    private val TRACK_COLOR = Color.argb(46, 142, 142, 147)
    private val COLOR_GREEN = Color.rgb(52, 199, 89)
    private val COLOR_AMBER = Color.rgb(255, 149, 0)
    private val COLOR_RED = Color.rgb(255, 59, 48)

    fun render(
        density: Float,
        sizeDp: Int,
        percent: Int?,
        charging: Boolean,
        cached: Boolean,
    ): Bitmap {
        val px = (sizeDp * density).roundToInt().coerceAtLeast(MIN_SIZE_PX)
        val bitmap = createBitmap(px, px)
        val canvas = Canvas(bitmap)
        val strokeWidth = px * STROKE_RATIO
        val inset = strokeWidth / 2f + 1f
        val bounds = RectF(inset, inset, px - inset, px - inset)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            color = TRACK_COLOR
        }
        canvas.drawOval(bounds, trackPaint)

        val clamped = percent?.coerceIn(0, 100) ?: return bitmap
        if (clamped <= 0) return bitmap

        val arcColor = when {
            charging -> COLOR_GREEN
            clamped <= LOW_BATTERY_RED_THRESHOLD -> COLOR_RED
            clamped <= LOW_BATTERY_YELLOW_THRESHOLD -> COLOR_AMBER
            else -> COLOR_GREEN
        }
        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            strokeCap = Paint.Cap.ROUND
            color = arcColor
            alpha = if (cached) CACHED_ARC_ALPHA else 255
        }
        val sweep = (clamped / 100f) * 360f
        canvas.drawArc(bounds, START_ANGLE, sweep, false, arcPaint)
        return bitmap
    }
}
