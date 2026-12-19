package com.example.planar.content

// The stream, the hit test and the reticle use this same fit rectangle.
// Surface coordinates are pixels. Desktop coordinates are normalized to [0, 1].
internal data class DesktopPoint(val x: Float, val y: Float)

internal class DesktopViewport(
    val width: Int, val height: Int, val sourceWidth: Int, val sourceHeight: Int,
    val zoomed: Boolean
) {
    private val scale = minOf(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight) *
        if (zoomed) 2f else 1f
    val drawnWidth = sourceWidth * scale
    val drawnHeight = sourceHeight * scale
    private val offsetX = (width - drawnWidth) / 2f
    private val offsetY = (height - drawnHeight) / 2f

    fun pan(x: Float, y: Float): DesktopPoint {
        val dx = (-offsetX).coerceAtLeast(0f)
        val dy = (-offsetY).coerceAtLeast(0f)
        return DesktopPoint(x.coerceIn(-dx, dx), y.coerceIn(-dy, dy))
    }

    fun screen(p: DesktopPoint, pan: DesktopPoint) =
        DesktopPoint(offsetX + pan.x + p.x * drawnWidth, offsetY + pan.y + p.y * drawnHeight)

    fun target(x: Float, y: Float, pan: DesktopPoint, dragging: Boolean): DesktopPoint? {
        val u = (x - (offsetX + pan.x)) / drawnWidth
        val v = (y - (offsetY + pan.y)) / drawnHeight
        // Ignore initial hits in the letterbox but let a held drag reach the last pixel.
        if (!dragging && (u !in -0.000001f..1.000001f || v !in -0.000001f..1.000001f)) return null
        return DesktopPoint(u.coerceIn(0f, 1f), v.coerceIn(0f, 1f))
    }

    fun relative(start: DesktopPoint, dx: Float, dy: Float) = DesktopPoint(
        (start.x + dx / drawnWidth).coerceIn(0f, 1f),
        (start.y + dy / drawnHeight).coerceIn(0f, 1f)
    )
}

// A precise tap starts from the actual down position. While held, motion adjusts
// the point slowly. Release uses the last preview, never the final up event's jump.
internal class PreciseTap(
    private val view: DesktopViewport,
    private val pan: DesktopPoint,
    private val first: DesktopPoint,
    private val density: Float
) {
    private val anchor = view.screen(first, pan)
    var point: DesktopPoint? = first
        private set

    fun adjust(dx: Float, dy: Float) {
        if (point == null) return
        val distance = kotlin.math.sqrt(dx * dx + dy * dy)
        if (!distance.isFinite() || distance > 168f * density) {
            point = null
            return
        }
        val fraction = if (distance <= 4f * density) 0f else (1f - 4f * density / distance) / 3f
        // Clamp to the visible portion even while the 2x desktop is panned.
        point = if (fraction == 0f) first else view.target(
            (anchor.x + dx * fraction).coerceIn(0f, view.width.toFloat()),
            (anchor.y + dy * fraction).coerceIn(0f, view.height.toFloat()),
            pan, true
        )
    }
}
