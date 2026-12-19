package com.example.planar.content

import kotlin.math.*

// Pure gesture logic. Positions are in metres, aligned with the panel (right, up,
// towards the screen). A ray hit is expressed in normalised desktop coordinates.
internal data class AirPoint(val x: Float, val y: Float, val z: Float) {
    fun finite() = x.isFinite() && y.isFinite() && z.isFinite()
    fun distance(b: AirPoint): Float = sqrt((x-b.x)*(x-b.x) + (y-b.y)*(y-b.y) + (z-b.z)*(z-b.z))
    fun lateral(b: AirPoint): Float = hypot(x-b.x, y-b.y)
}

internal enum class AirPose { REST, INDEX, PALM }

internal object AirGeometry {
    // Use joint extension rather than finger direction, so a tilted hand can still point.
    fun extended(wrist: AirPoint, base: AirPoint, middle: AirPoint, distal: AirPoint, end: AirPoint): Boolean {
        val chain = base.distance(middle) + middle.distance(distal) + distal.distance(end)
        return chain in .025f.. .17f && base.distance(end) >= chain * .89f &&
            wrist.distance(end) > wrist.distance(middle) + .010f
    }

    fun pose(index: Boolean, middle: Boolean, ring: Boolean, little: Boolean, pinching: Boolean): AirPose =
        when {
            pinching || !index -> AirPose.REST
            middle && (ring || little) -> AirPose.PALM
            !middle && !ring -> AirPose.INDEX
            else -> AirPose.REST
        }

    // Both points here are in SpatialView local pixels. Positive Z faces the user.
    fun ray(base: AirPoint, tip: AirPoint, view: DesktopViewport, pan: DesktopPoint): DesktopPoint? {
        if (!base.finite() || !tip.finite() || tip.z < 0f) return null
        val dz = base.z - tip.z
        if (dz <= .001f || dz < base.distance(tip) * .24f) return null
        val distance = tip.z / dz
        val x = tip.x + (tip.x - base.x) * distance
        val y = tip.y + (tip.y - base.y) * distance
        if (x !in 0f..view.width.toFloat() || y !in 0f..view.height.toFloat()) return null
        return view.target(x, y, pan, false)
    }
}

internal data class AirResult(
    val point: DesktopPoint?, val op: Int, val hint: String,
    val progress: Float = 0f, val reason: String? = null, val locked: Boolean = false
)

internal class AirMotion(private val twoHands: Boolean = false) {
    private val lock = AirLock(twoHands)
    val confirmationReady get() = lock.ready
    var interruption = ""
        private set
    private var palmStart = -1L
    private var palmOrigin = AirPoint(0f, 0f, 0f)
    private var previous = AirPose.REST
    private var lastTime = -1L
    private var lastResult: AirResult? = null
    private var since = 0L
    private var origin = AirPoint(0f, 0f, 0f)
    private var cursor: DesktopPoint? = null
    private var lastSent: DesktopPoint? = null
    private var lastMove = -100L
    private var settled = 0L
    private var pressStart = -1L
    private var armed = false
    private var pressed = false
    private var cooldown = 0L
    private var swiped = false
    private var lastTarget: DesktopPoint? = null
    private var leadAt = -1L
    private var peak = 0f
    private var palmSamples = 0
    private var lastPalm = AirPoint(0f, 0f, 0f)
    private var lastAim: DesktopPoint? = null

    fun missing(now: Long): AirResult? {
        if (now == lastTime) return lastResult?.copy(op = 0, reason = null)
        if (lastTime < 0 || now < lastTime || now - lastTime > 240) return null
        lock.pausePointing(lastTime) ?: return null
        val result = lock.pausePointing(now) ?: return null
        lastTime = now
        return result.copy(hint = "主手追踪中断 · 点击暂停").also { lastResult = it }
    }

    fun lost() {
        palmStart = -1L
        lock.reset()
        previous = AirPose.REST
        cursor = null
        lastAim = null
        lastSent = null
        lastTarget = null
        lastTime = -1
        lastResult = null
        armed = false
        pressed = false
        pressStart = -1
    }

    @JvmOverloads
    fun sample(now: Long, pose: AirPose, position: AirPoint, hit: DesktopPoint?,
               other: OtherHand = OtherHand.MISSING): AirResult {
        interruption = ""
        // elapsedRealtime() is millisecond-resolution. Equal timestamps do not
        // mean tracking was lost and must not advance or repeat any command.
        if (now == lastTime) lastResult?.let { return it.copy(op = 0, reason = null) }
        return advance(now, pose, position, hit, other).also { lastResult = it }
    }

    private fun advance(now: Long, pose: AirPose, position: AirPoint, hit: DesktopPoint?,
                        other: OtherHand): AirResult {
        if (!position.finite()) {
            lost()
            return AirResult(null, 0, "手部位置无效")
        }
        if (lastTime >= 0 && (now < lastTime || now - lastTime > 145)) {
            val gap = now - lastTime
            if (lock.active) interruption = "采样间隔 ${gap}ms"
            if (gap !in 146..240 || !twoHands || pose != AirPose.INDEX ||
                lock.pausePointing(lastTime) == null) lost()
        }
        if (pose != AirPose.PALM) palmStart = -1L
        if (twoHands && lock.active && pose == AirPose.PALM) {
            if (palmStart < 0) {
                palmStart = now
                palmOrigin = position
            }
            interruption = "主手张掌"
            if (now - palmStart < 100 && position.lateral(palmOrigin) < .035f) {
                lock.pausePointing(now)?.let {
                    lastTime = now
                    return it
                }
            }
        }
        if (pose == AirPose.REST) {
            if (lock.active) interruption = "主手指型"
            lock.pausePointing(now)?.let {
                lastTime = now
                return it
            }
            lock.reset()
            previous = AirPose.REST
            lastTime = now
            return AirResult(null, 0, "伸出食指瞄准，张开手掌滑动")
        }
        val elapsed = (now - lastTime).coerceIn(1L, 70L)
        lastTime = now
        if (pose != previous) {
            lock.reset()
            previous = pose
            origin = position
            since = now
            settled = now
            leadAt = -1L
            cursor = null
            lastAim = null
            armed = false
            pressed = false
            pressStart = -1
            lastPalm = position
            palmSamples = 0
            if (pose == AirPose.PALM && palmStart >= 0 && palmStart < now) {
                origin = palmOrigin
                since = palmStart
                lastPalm = palmOrigin
                palmSamples = 1
            }
            palmStart = -1L
            swiped = false
        }
        return if (pose == AirPose.PALM) swipe(now, position) else point(now, position, hit, elapsed, other)
    }

    // Preserve large movements. Suppress isolated jumps and small tremors near the target.
    private fun filter(hit: DesktopPoint, dt: Long): DesktopPoint {
        val recent = lastAim
        lastAim = hit
        val old = cursor ?: return hit
        val dx = hit.x - old.x
        val dy = hit.y - old.y
        val distance = hypot(dx, dy)
        if (distance <= .0026f) return old
        val previousOutlier = recent != null && hypot(recent.x - old.x, recent.y - old.y) > .025f
        val timeConstant = when {
            distance > .065f && previousOutlier -> 20f
            distance > .025f && previousOutlier -> 39f
            distance > .012f -> 68f
            else -> 105f
        }
        val alpha = 1f - exp(-dt / timeConstant)
        return DesktopPoint(old.x + dx * alpha, old.y + dy * alpha)
    }

    private fun point(now: Long, p: AirPoint, hit: DesktopPoint?, elapsed: Long, other: OtherHand): AirResult {
        if (hit == null || hit.x !in 0f..1f || hit.y !in 0f..1f) {
            lock.reset()
            interruption = "指向出界"
            val cancelled = pressStart >= 0
            pressStart = -1
            pressed = false
            armed = false
            settled = now
            cursor = null
            lastAim = null
            origin = p
            return AirResult(null, 0, if (cancelled) "出界 · 本次已取消" else "请将食指指向电脑画面")
        }
        val depth = p.z - origin.z
        val drift = p.lateral(origin)
        // Capture the last stable aim as soon as intentional forward travel begins.
        if (!twoHands && pressStart < 0 && armed && depth in .008f.. .09f && drift <= .023f && now >= cooldown) {
            lock.reset()
            pressStart = now
            leadAt = -1L
            peak = 0f
            pressed = false
        }
        if (pressStart < 0) {
            val wasLocked = lock.active
            val held = lock.hold(now, hit, other)
            if (wasLocked && held == null && interruption.isEmpty()) interruption = "主手移位"
            if (held != null) {
                if (held.op == 6) {
                    cooldown = now + 320
                    lastSent = held.point
                    lastTarget = held.point
                    armed = false
                    settled = now
                }
                return held
            }
        }
        if (pressStart >= 0) {
            val duration = now - pressStart
            peak = maxOf(peak, depth)
            fun finish(text: String, click: Boolean): AirResult {
                pressStart = -1
                pressed = false
                armed = false
                settled = now
                origin = p
                lastAim = cursor
                if (click) {
                    cooldown = now + 320
                    lastSent = cursor
                    lastTarget = cursor
                }
                return AirResult(cursor, if (click) 6 else 0, text, if (click) 1f else 0f,
                    if (click) null else text)
            }
            if (duration > 650 || drift > .044f || depth > .12f || depth < -.035f) {
                return finish("动作偏大或超时 · 重新瞄准", false)
            }
            if (depth >= .020f && drift <= .030f && duration <= 330) pressed = true
            // A partial return is enough. A stationary finger, a single noise spike
            // or a lost hand never generate a click merely because time passed.
            if (pressed && peak - depth >= .008f) {
                val ok = duration >= 45 && drift <= .036f
                return finish(if (ok) "单击" else "动作过快或偏移过大", ok)
            }
            if (!pressed && (peak - depth >= .006f || duration > 330)) {
                val mm = (peak * 1000).roundToInt()
                return finish(if (peak < .020f) "前戳 $mm mm · 请达到 20 mm" else "请向前轻戳，减少横移", false)
            }
            return AirResult(cursor, 0,
                if (pressed) "已锁定 · 回收约 1 厘米" else "前戳 ${(peak * 1000).roundToInt()} / 20 mm",
                (peak / .020f).coerceIn(0f, 1f), locked = true)
        }
        // A small forward motion can swing the projected ray before crossing
        // the poke threshold. Keep the pre-stroke point for this short lead-in.
        if (!twoHands && armed && depth in .0035f.. .008f && drift <= .010f) {
            if (leadAt < 0) leadAt = now
            if (now - leadAt <= 70) return AirResult(cursor, 0, "向前轻戳", depth / .020f)
        } else leadAt = -1L
        val old = cursor
        val difference = if (old == null) 1f else hypot(hit.x - old.x, hit.y - old.y)
        val filtered = filter(hit, elapsed)
        cursor = filtered
        if (drift > .018f || depth < -.012f || depth > .012f || difference > .065f) {
            origin = p
            settled = now
            armed = false
        }
        if (!armed && now - settled >= 85 && now >= cooldown) {
            origin = p
            armed = true
            settled = now
        } else if (armed && abs(depth) < .0035f) {
            origin = origin.copy(z = origin.z + depth * .10f)
        }
        val locked = now >= cooldown && lock.acquire(now, filtered, hit, other)
        if (locked && !twoHands) {
            origin = p
            armed = true
        }
        val sent = lastSent
        val moving = sent == null || hypot(filtered.x - sent.x, filtered.y - sent.y) > .0015f
        val send = if (locked) sent != filtered else moving && now - lastMove >= 33 && now - since >= 70
        if (send) {
            lastMove = now
            lastSent = filtered
            lastTarget = filtered
        }
        val hint = when {
            locked -> lock.hint(other)
            twoHands -> "瞄准并稍停，等待金环"
            armed -> "已瞄准 · 等待金环或轻戳 2–3 厘米再收回"
            else -> "瞄准中"
        }
        return AirResult(filtered, if (send) 5 else 0, hint, locked = locked)
    }

    private fun swipe(now: Long, p: AirPoint): AirResult {
        val previousPoint = lastTarget ?: DesktopPoint(.5f, .5f)
        fun feedback(text: String, op: Int = 0) = AirResult(previousPoint, op, text)
        if (swiped) return feedback("收拢手指后再划")
        fun restart() {
            origin = p
            lastPalm = p
            since = now
            palmSamples = 1
        }
        if (now < cooldown) {
            restart()
            return feedback("准备下一次划动")
        }
        // Starting while in motion is valid. Rebase on slow resting drift, never
        // discard the first part of a fast stroke just because the palm is moving.
        if (now - since > 650 || abs(p.z - origin.z) > .075f) {
            restart()
            return feedback("保持掌心平移")
        }
        val dx = p.x - origin.x
        val dy = p.y - origin.y
        val step = p.lateral(lastPalm)
        if (step > .13f) {
            restart()
            return feedback("请平稳划动")
        }
        lastPalm = p
        palmSamples++
        if (p.lateral(origin) < .012f && now - since > 180) {
            restart()
            return feedback("张掌左右切换标签 · 上下滚动")
        }
        val op = when {
            palmSamples < 3 || now - since < 65 -> 0
            abs(dx) >= .085f && abs(dx) > 1.55f * abs(dy) -> if (dx < 0) 15 else 14
            abs(dy) >= .082f && abs(dy) > 1.7f * abs(dx) -> if (dy > 0) 11 else 12
            else -> 0
        }
        if (op == 0) {
            val travel = (maxOf(abs(dx),abs(dy)) * 100).roundToInt()
            return feedback(if (travel < 2) "张掌左右切换标签 · 上下滚动" else "已划 $travel cm · 继续沿一个方向划")
        }
        swiped = true
        cooldown = now + 380
        val label = when (op) {
            15 -> "下一标签"
            14 -> "上一标签"
            11 -> "向上滚动"
            else -> "向下滚动"
        }
        return feedback(label, op)
    }
}
