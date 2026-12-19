package com.example.planar.content

import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint.Index
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.ui.foundation.content.SpatialView

private fun Vector3.point() = AirPoint(x, y, z)

private fun HandPose.fingerPose(): AirPose {
    val wrist = this[Index.WRIST].position.point()
    fun straight(a: Index, b: Index, c: Index, d: Index) = AirGeometry.extended(
        wrist, this[a].position.point(), this[b].position.point(), this[c].position.point(), this[d].position.point()
    )
    val close = this[Index.THUMB_TIP].position.point().distance(this[Index.INDEX_TIP].position.point()) < .019f
    return AirGeometry.pose(
        straight(Index.INDEX_PROXIMAL, Index.INDEX_INTERMEDIATE, Index.INDEX_DISTAL, Index.INDEX_TIP),
        straight(Index.MIDDLE_PROXIMAL, Index.MIDDLE_INTERMEDIATE, Index.MIDDLE_DISTAL, Index.MIDDLE_TIP),
        straight(Index.RING_PROXIMAL, Index.RING_INTERMEDIATE, Index.RING_DISTAL, Index.RING_TIP),
        straight(Index.LITTLE_PROXIMAL, Index.LITTLE_INTERMEDIATE, Index.LITTLE_DISTAL, Index.LITTLE_TIP),
        close
    )
}

private fun HandPose?.confirmation(): OtherHand {
    if (this == null || handJoints.size < 26 || handJoints.any { !it.position.point().finite() }) {
        return OtherHand.MISSING
    }
    val wrist = this[Index.WRIST].position.point()
    fun curl(a: Index, b: Index, c: Index, d: Index) = FistGeometry.curl(
        wrist, this[a].position.point(), this[b].position.point(), this[c].position.point(), this[d].position.point()
    )
    return FistGeometry.classify(
        curl(Index.INDEX_PROXIMAL, Index.INDEX_INTERMEDIATE, Index.INDEX_DISTAL, Index.INDEX_TIP),
        curl(Index.MIDDLE_PROXIMAL, Index.MIDDLE_INTERMEDIATE, Index.MIDDLE_DISTAL, Index.MIDDLE_TIP),
        curl(Index.RING_PROXIMAL, Index.RING_INTERMEDIATE, Index.RING_DISTAL, Index.RING_TIP),
        curl(Index.LITTLE_PROXIMAL, Index.LITTLE_INTERMEDIATE, Index.LITTLE_DISTAL, Index.LITTLE_TIP)
    )
}

private class PanelSpace(private val root: Entity) {
    private var stableAt = 0L
    private var start: AirPoint? = null
    private var physicalScale: Vector3? = null

    fun process(content: SpatialViewContent, view: DesktopViewport, pan: DesktopPoint, s: AirSession, sample: HandFrame) {
        if (sample === s.lastFrame || !s.accepting(sample.at) || view.width <= 0 || view.height <= 0) return
        // A burst of callbacks may share a single elapsedRealtime tick.
        // Drop extras before calibration, pose decoding and missing-hand handling.
        if (sample.at == s.lastFrame?.at) {
            s.sameTick++
            return
        }
        s.lastFrame = sample
        val data = sample.data
        val hand = if (s.right) data.right else data.left
        val now = SystemClock.elapsedRealtime()
        if (!s.enforceLimits(now)) return
        if (now - sample.at > 140) {
            start = null
            s.lost("追踪数据延迟过高 · 等待新数据", "数据过期")
            return
        }
        if (hand == null) {
            start = null
            s.missing(sample.at, when {
                data.left == null && data.right == null -> "追踪已启动 · 未看到双手，请举手"
                s.right -> "只看到左手 · 举起右手或点「换左手」"
                else -> "只看到右手 · 举起左手或点「换右手」"
            })
            return
        }
        if (hand.handJoints.size < 26 || hand.handJoints.any { !it.position.point().finite() } ||
            hand[Index.WRIST].position.point().distance(hand[Index.INDEX_PROXIMAL].position.point()) !in .025f.. .20f) {
            start = null
            s.lost("手部位置暂不可用", "关节无效")
            return
        }
        s.lastSeen = sample.at
        val pose = hand.fingerPose()
        if (pose == AirPose.REST) {
            start = null
            s.event(sample.at, s.motion.sample(sample.at, pose, AirPoint(0f, 0f, 0f), null))
            return
        }
        // WorldScale.Dynamic may resize the window. Use metres for stroke thresholds.
        // Keep the projected ray in the original view coordinates.
        fun local(index: Index) = root.convertPositionFrom(hand[index].position, null)
        fun pixel(point: Vector3) = content.convertPosition(point, root, ViewCoordinateSpace.Local).point()
        val tip = local(if (pose == AirPose.INDEX) Index.INDEX_TIP else Index.PALM)
        val scale = physicalScale ?: root.convertScaleTo(Vector3.ONE, null).also {
            if (it.x in .01f..100f && it.y in .01f..100f && it.z in .01f..100f) physicalScale = it
        }
        if (physicalScale == null) {
            s.lost("正在定位窗口")
            return
        }
        val position = AirPoint(tip.x * scale.x, tip.y * scale.y, -tip.z * scale.z)
        if (!position.finite()) {
            s.lost("手部位置暂不可用", "关节无效")
            return
        }
        val hit = when {
            pose == AirPose.PALM -> null
            !s.relative -> AirGeometry.ray(pixel(local(Index.INDEX_PROXIMAL)), pixel(tip), view, pan)
            else -> {
                // Relative mapping also works when the finger ray misses the panel.
                // Capture a neutral hand pose, map 36 cm of travel across the desktop.
                if (s.anchor == null) {
                    val origin = start
                    if (origin == null || origin.distance(position) > .022f) {
                        start = position
                        stableAt = sample.at
                    }
                    if (sample.at - stableAt < 300) {
                        s.hint = "已看到食指 · 保持不动，正在居中 ${(sample.at - stableAt) / 3}%"
                        return
                    }
                    s.anchor = position
                    start = null
                }
                val anchor = s.anchor ?: return
                val pixelsPerMetre = view.drawnWidth / .36f
                view.target(view.width / 2f + (position.x - anchor.x) * pixelsPerMetre,
                    view.height / 2f - (position.y - anchor.y) * pixelsPerMetre, pan, false)
            }
        }
        if (pose == AirPose.INDEX && hit == null) {
            val result = s.motion.sample(sample.at, pose, position, null)
            s.event(sample.at, result.copy(hint = if (s.relative) "已移出画面 · 手移回中心或重新居中"
                else "指向未落入画面 · 可改平移瞄准"))
            return
        }
        val other = if (s.twoHands && pose == AirPose.INDEX) {
            (if (s.right) data.left else data.right).confirmation()
        } else OtherHand.MISSING
        s.event(sample.at, s.motion.sample(sample.at, pose, position, hit, other))
    }
}

@Composable
internal fun AirSensor(session: AirSession, view: DesktopViewport, pan: DesktopPoint, modifier: Modifier) {
    val root = remember(session) { Entity() }
    val space = remember(session, view, session.motion) { PanelSpace(root) }
    DisposableEffect(root) {
        onDispose { runCatching { root.destroy() } }
    }
    var surface by remember(root) { mutableStateOf<SpatialViewContent?>(null) }
    SpatialView(modifier = modifier) { content, _ ->
        content.addEntity(root)
        surface = content
    }
    // Process exactly the newest hand sample on the UI thread, independent of JPEG delivery.
    LaunchedEffect(surface, space, pan) {
        val content = surface ?: return@LaunchedEffect
        // A lock belongs to one mapping of the desktop to the window.
        if (session.locked || session.cursor != null) session.lost("画面已调整，请重新瞄准", "画面调整")
        snapshotFlow { session.frame }.collect { frame ->
            if (frame != null) {
                try {
                    space.process(content, view, pan, session, frame)
                } catch (_: Exception) {
                    session.stop("无法换算手部位置，请退出后重试")
                }
            }
        }
    }
}
