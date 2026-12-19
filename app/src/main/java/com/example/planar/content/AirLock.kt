package com.example.planar.content

import kotlin.math.hypot

internal enum class OtherHand { MISSING, OPEN, BETWEEN, FIST }

internal enum class FingerShape { STRAIGHT, BENT, PARTIAL }

internal object FistGeometry {
    // A missing or partly tracked finger isn't evidence of a fist.
    fun curl(wrist: AirPoint, base: AirPoint, middle: AirPoint, distal: AirPoint, end: AirPoint): FingerShape? {
        val first = base.distance(middle)
        val second = middle.distance(distal)
        val third = distal.distance(end)
        if (minOf(first, second, third) < .003f) return null
        val chain = first + second + third
        val palm = wrist.distance(base)
        if (chain !in .025f.. .17f || palm !in .025f.. .20f) return null
        val ratio = base.distance(end) / chain
        return when {
            ratio >= .89f && wrist.distance(end) > wrist.distance(middle) + .010f -> FingerShape.STRAIGHT
            ratio <= .76f && wrist.distance(end) < palm * 1.4f -> FingerShape.BENT
            else -> FingerShape.PARTIAL
        }
    }

    fun classify(index: FingerShape?, middle: FingerShape?, ring: FingerShape?, little: FingerShape?): OtherHand {
        if (index == null || middle == null || ring == null || little == null) return OtherHand.MISSING
        return when {
            // Any three straight fingers can establish an open palm. Keep the
            // stricter index + middle requirement for a deliberate click.
            listOf(index, middle, ring, little).count { it == FingerShape.STRAIGHT } >= 3 -> OtherHand.OPEN
            index == FingerShape.BENT && middle == FingerShape.BENT &&
                (ring == FingerShape.BENT || little == FingerShape.BENT) -> OtherHand.FIST
            else -> OtherHand.BETWEEN
        }
    }
}

// Freeze a visible point before the confirmation gesture. Nothing here runs on
// a timer: each transition needs a current, in-bounds pointing sample.
internal class AirLock(private val twoHands: Boolean) {
    private var candidate: DesktopPoint? = null
    private var since = 0L
    private var awayAt = -1L
    private var awayX = 0f
    private var awayY = 0f
    val active get() = target != null
    private var closingAt = -1L
    private var fistAt = -1L
    private var lastOpen = -1L
    private var openSince = -1L
    private var target: DesktopPoint? = null
    var ready = false
        private set

    private fun disarm() {
        ready = false
        openSince = -1L
        lastOpen = -1L
        closingAt = -1L
        fistAt = -1L
    }

    fun reset() {
        disarm()
        interruptedAt = -1L
        target = null
        candidate = null
        awayAt = -1L
    }

    private fun offset(a: DesktopPoint, b: DesktopPoint) = hypot(a.x - b.x, (a.y - b.y) * .6f)

    // Secondary-hand evidence controls permission to click, never cursor stability.
    private fun observeOpen(now: Long, other: OtherHand) {
        // Tolerate a short run of ambiguous finger shapes between two
        // observed open palms. Missing samples and fists still break the run.
        if (other != OtherHand.OPEN) {
            if (other != OtherHand.BETWEEN || now - lastOpen > 60) openSince = -1L
            return
        }
        if (openSince < 0 || now - lastOpen > 145) openSince = now
        lastOpen = now
        if (now - openSince >= 80) ready = true
    }

    fun acquire(now: Long, shown: DesktopPoint, raw: DesktopPoint, other: OtherHand): Boolean {
        if (offset(raw, shown) > (if (twoHands) .035f else .026f)) {
            reset()
            return false
        }
        val start = candidate
        if (start == null || offset(start, shown) > (if (twoHands) .016f else .010f)) {
            reset()
            candidate = shown
            since = now
        }
        if (twoHands) {
            if (other == OtherHand.MISSING || other == OtherHand.FIST) disarm()
            observeOpen(now, other)
        }
        if (now - since < 160 || offset(raw, shown) > (if (twoHands) .025f else .015f)) return false
        target = shown
        return true
    }

    private var interruptedAt = -1L
    fun pausePointing(now: Long): AirResult? {
        val saved = target ?: return null
        if (!twoHands) return null
        disarm()
        awayAt = -1L
        if (interruptedAt < 0) interruptedAt = now
        if (now - interruptedAt > 240) return null
        return AirResult(saved, 0, "请保持主手食指伸直 · 点击暂停", locked = true)
    }

    fun hint(other: OtherHand) = when {
        !twoHands -> "已锁定 · 前戳后收回"
        other == OtherHand.MISSING -> "已锁定 · 请举起副手"
        !ready -> "已锁定 · 请张开副手"
        other == OtherHand.FIST -> "保持握拳"
        else -> "已锁定 · 副手握拳单击"
    }

    fun hold(now: Long, hit: DesktopPoint, other: OtherHand): AirResult? {
        val saved = target ?: return null
        val distance = offset(saved, hit)
        if (interruptedAt >= 0) {
            if (now - interruptedAt > 240 || distance > .03f) {
                reset()
                return null
            }
            interruptedAt = -1L
        }
        val closing = twoHands && ready && (other == OtherHand.BETWEEN || other == OtherHand.FIST)
        // Allow a short correction, but do not pin a cursor across a deliberate move.
        if (distance > (if (twoHands) .030f else .015f)) {
            // Consistent travel releases the lock. Opposing tremors do not
            // accumulate as a single continuous movement away from the target.
            val dx = hit.x - saved.x
            val dy = (hit.y - saved.y) * .6f
            if (awayAt < 0 || (twoHands && dx * awayX + dy * awayY < 0f)) {
                awayAt = now
                awayX = dx
                awayY = dy
            }
            val grace = when {
                closing -> 350
                twoHands && distance < .04f -> 280
                else -> 90
            }
            if (now - awayAt >= grace || distance > (if (twoHands) .10f else .13f)) {
                reset()
                return null
            }
        } else awayAt = -1L
        if (twoHands) {
            if (other == OtherHand.MISSING || (other == OtherHand.OPEN && fistAt >= 0)) disarm()
            observeOpen(now, other)
            if (other == OtherHand.OPEN) closingAt = -1L
            if (closing) {
                if (closingAt < 0) closingAt = now
                if (now - closingAt > 600) disarm()
                else if (other == OtherHand.FIST) {
                    if (fistAt < 0) fistAt = now
                    if (now - fistAt >= 65) {
                        reset()
                        return AirResult(saved, 6, "单击", 1f)
                    }
                } else fistAt = -1L
            }
        }
        return AirResult(saved, 0, hint(other), locked = true)
    }
}
