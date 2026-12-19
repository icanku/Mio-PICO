package com.example.planar.content

import kotlin.math.hypot

// Keep the visible hover and the short history separate. A press clears the
// hover in Initial pass before awaitFirstDown sees it in Main pass.
internal class PinchHistory {
    private data class Sample(val time: Long, val x: Float, val y: Float)
    private val trail = ArrayDeque<Sample>()
    fun clear() = trail.clear()
    fun add(time: Long, x: Float, y: Float) {
        if (trail.isNotEmpty() && time < trail.last().time) clear()
        while (trail.isNotEmpty() && (time - trail.first().time > 240 || trail.size >= 48)) trail.removeFirst()
        trail.addLast(Sample(time, x, y))
    }

    fun take(time: Long, x: Float, y: Float, density: Float, view: DesktopViewport, pan: DesktopPoint): DesktopPoint? {
        val samples = trail.toList()
        clear()
        val last = samples.lastOrNull() ?: return null
        if (time - last.time !in 0..160 || hypot(last.x-x,last.y-y) > 48*density) return null
        // Prefer a stable patch immediately before finger closure. Don't average
        // across targets or reuse an old position after a deliberate move.
        for (end in samples.indices.reversed()) {
            val p = samples[end]
            if (time - p.time !in 40..165) continue
            val window = samples.take(end+1).takeLastWhile { p.time - it.time <= 95 }
            if (p.time - window.first().time < 45) continue
            if (window.any { hypot(it.x-p.x,it.y-p.y) > 7*density }) continue
            if (hypot(p.x-x,p.y-y) > 48*density) break
            if (samples.drop(end+1).any { hypot(it.x-p.x,it.y-p.y) > 48*density }) break
            return view.target(p.x,p.y,pan,false)
        }
        return if (hypot(last.x-x,last.y-y) <= 24*density) view.target(last.x,last.y,pan,false) else null
    }
}

// Rebase on the held position so the initial closing impulse never enters
// the magnified adjustment, even if the user holds still for a long time.
internal class PinchHold(view: DesktopViewport, pan: DesktopPoint, first: DesktopPoint, private val density: Float) {
    private val tap = PreciseTap(view, pan, first, density)
    val point get() = tap.point
    private var x = 0f
    private var y = 0f
    var adjusting = false
        private set

    fun move(age: Long, dx: Float, dy: Float) {
        val distance = hypot(dx,dy)
        if (!distance.isFinite() || distance > 168*density) {
            tap.adjust(Float.NaN,0f)
            return
        }
        if (age < 260) return
        if (!adjusting) {
            adjusting = true
            x = dx
            y = dy
        }
        tap.adjust(dx-x,dy-y)
    }
}
