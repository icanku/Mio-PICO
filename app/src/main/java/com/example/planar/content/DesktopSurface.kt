package com.example.planar.content

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private enum class Mode(val title: String) { VIEW("观看"), DIRECT("直控"), PRECISE("精点"), PAD("触控板") }
private enum class Panel { CLOSED, TOOLS, AIR, MOUSE, DISPLAY, STATS, EXIT }
private enum class Reticle(val title: String, val diameter: Int) {
    SMALL("小", 8), MEDIUM("中", 12), LARGE("大", 16), OFF("关", 0)
}

private class Controls(val stream: DesktopStream) {
    var panel by mutableStateOf(Panel.CLOSED)
    var mode by mutableStateOf(Mode.VIEW)
        private set
    var zoomed by mutableStateOf(false)
    var reticle by mutableStateOf(Reticle.SMALL)
    var hover by mutableStateOf<DesktopPoint?>(null)
    var aim by mutableStateOf<DesktopPoint?>(null)
    var cancelled by mutableStateOf(false)
    var air by mutableStateOf<AirSession?>(null)
    var adjusting by mutableStateOf(false)
    var pressing by mutableStateOf(false)

    fun select(next: Mode) {
        if (next != Mode.VIEW && (!stream.allowed || stream.paused)) return
        stream.release()
        hover = null
        if (next == Mode.VIEW) aim = null
        if (next == Mode.PAD && aim == null) aim = stream.pointer ?: DesktopPoint(.5f, .5f)
        mode = next
    }

    // Preview must never move the PC mouse or change the target of toolbar commands.
    fun action(op: Int) {
        if (mode != Mode.VIEW && panel != Panel.EXIT) (aim ?: stream.pointer)?.let { stream.mouse(op, it) }
    }
}

@Composable
internal fun DesktopSurface(stream: DesktopStream, onStop: () -> Unit) {
    val c = remember(stream) { Controls(stream) }
    LaunchedEffect(stream.allowed) {
        if (!stream.allowed && c.mode != Mode.VIEW) c.select(Mode.VIEW)
    }
    c.air?.let { air ->
        key(air) { AirRuntime(air) }
        LaunchedEffect(stream.allowed, stream.paused) {
            if (air.live && (!stream.allowed || stream.paused)) air.setControl(false)
        }
    }
    // Keep the V0.4 desktop area. The extra 160 dp are only for the side rail.
    // The strips above and below the desktop never accept app commands.
    Row(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Spacer(Modifier.height(20.dp))
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().background(Color.Black)) {
                DesktopCanvas(c)
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
                DesktopStatus(c)
            }
        }
        Spacer(Modifier.width(24.dp))
        Box(Modifier.width(136.dp).fillMaxHeight().padding(vertical = 88.dp).clipToBounds(),
            contentAlignment = Alignment.Center) {
            key(c.panel) { SideTools(c, onStop) }
        }
    }
}

@Composable
private fun DesktopCanvas(c: Controls) {
    val stream = c.stream
    var area by remember { mutableStateOf(IntSize.Zero) }
    val source = stream.size
    val viewport = remember(area, source, c.zoomed) {
        DesktopViewport(area.width, area.height, source.width, source.height, c.zoomed)
    }
    var pan by remember(viewport) { mutableStateOf(DesktopPoint(0f, 0f)) }
    val history = remember(viewport, c.mode) { PinchHistory() }
    val mode = c.mode
    val enabled = stream.allowed && !stream.paused && c.panel != Panel.EXIT
    val interactive = enabled && mode != Mode.VIEW && c.air == null
    val canPan = c.zoomed && mode == Mode.VIEW && c.panel != Panel.EXIT && c.air == null
    Box(Modifier.fillMaxSize().onSizeChanged { area = it }
        .pointerInput(viewport, interactive, mode, history) {
            if (!interactive || mode == Mode.PAD) return@pointerInput
            // Optional unpressed pointer events only. No eye-tracking permission or synthetic gaze.
            try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val input = event.changes.firstOrNull()
                        c.hover = if ((event.type == PointerEventType.Enter || event.type == PointerEventType.Move)
                            && input != null && !input.pressed && !input.previousPressed && !c.pressing) {
                            viewport.target(input.position.x, input.position.y, pan, false)
                        } else null
                        if (mode == Mode.PRECISE) {
                            if (input != null && c.hover != null) {
                                history.add(input.uptimeMillis, input.position.x, input.position.y)
                            } else if (input?.pressed != true) history.clear()
                        }
                    }
                }
            } finally { history.clear(); c.hover = null }
        }
        .pointerInput(viewport, interactive, mode, canPan, history) {
            if (canPan) {
                detectDragGestures { change, delta ->
                    change.consume()
                    pan = viewport.pan(pan.x + delta.x, pan.y + delta.y)
                }
            } else if (interactive) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val hit = viewport.target(down.position.x, down.position.y, pan, false)
                        ?: return@awaitEachGesture
                    val first = when (mode) {
                        Mode.PAD -> c.aim ?: return@awaitEachGesture
                        Mode.PRECISE -> history.take(down.uptimeMillis, down.position.x, down.position.y,
                            density, viewport, pan) ?: hit
                        else -> hit
                    }
                    down.consume()
                    if (mode == Mode.PRECISE) {
                        val tap = PinchHold(viewport, pan, first, density)
                        val previous = c.aim
                        c.aim = first
                        c.pressing = true
                        c.cancelled = false
                        var committed = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                                if (c.panel == Panel.EXIT || c.mode != mode || !stream.allowed || stream.paused) break
                                change.consume()
                                if (!change.pressed) {
                                    // Never feed release jitter back into a previously shown target.
                                    if (event.type == PointerEventType.Release && tap.point != null) {
                                        stream.mouse(6, tap.point!!)
                                        committed = true
                                    }
                                    break
                                }
                                val delta = change.position - down.position
                                tap.move(change.uptimeMillis - down.uptimeMillis, delta.x, delta.y)
                                c.adjusting = tap.adjusting
                                c.cancelled = tap.point == null
                                c.aim = tap.point
                            }
                        } finally {
                            if (!committed && c.mode == mode) c.aim = previous
                            c.adjusting = false
                            c.pressing = false
                            c.cancelled = false
                        }
                        return@awaitEachGesture
                    }
                    c.aim = first
                    c.pressing = true
                    var moving = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                            val delta = change.position - down.position
                            if (!moving && change.pressed && delta.getDistance() > 9.dp.toPx()) {
                                moving = true
                                if (mode == Mode.DIRECT) stream.mouse(9, first)
                            }
                            if (moving && change.pressed) {
                                val pos = change.position
                                c.aim = if (mode == Mode.DIRECT) viewport.target(pos.x, pos.y, pan, true)
                                    else viewport.relative(first, delta.x, delta.y)
                                c.action(5)
                            }
                            change.consume()
                            if (!change.pressed) {
                                if (!moving) c.action(if (change.uptimeMillis - down.uptimeMillis >= 600) 8 else 6)
                                break
                            }
                        }
                    } finally {
                        if (moving && mode == Mode.DIRECT) stream.release()
                        c.pressing = false
                    }
                }
            }
        }) {
        Canvas(Modifier.fillMaxSize()) {
            val image = stream.picture ?: return@Canvas
            if (area == IntSize.Zero || image.width != source.width || image.height != source.height) return@Canvas
            val origin = viewport.screen(DesktopPoint(0f, 0f), pan)
            translate(origin.x, origin.y) {
                scale(viewport.drawnWidth / image.width, viewport.drawnHeight / image.height, Offset.Zero) {
                    drawImage(image)
                }
            }
            stream.meter.submitted(image)
        }
        val air = c.air
        if (air != null && air.started) {
            AirSensor(air, viewport, pan, Modifier.matchParentSize())
        }
        Canvas(Modifier.fillMaxSize()) {
            if (air != null) {
                val point = air.cursor ?: return@Canvas
                val pixel = viewport.screen(point, pan)
                val at = Offset(pixel.x, pixel.y)
                val tint = if (air.feedback.isNotEmpty()) Color(0xFFFFD897)
                    else if (air.live) Color(0xFF79EBCC) else Color(0xFFDFD1FF)
                val r = maxOf(5f, c.reticle.diameter * .5f).dp.toPx()
                drawCircle(Color(0xEE101326), r, at, style = Stroke(3.dp.toPx()))
                drawCircle(tint, r, at, style = Stroke(1.5.dp.toPx()))
                drawCircle(Color.Black, 1.8.dp.toPx(), at)
                drawCircle(tint, 1.dp.toPx(), at)
                if (air.locked) {
                    val ring = r + 5.dp.toPx()
                    drawCircle(Color(0xDD101326), ring, at, style = Stroke(4.dp.toPx()))
                    drawCircle(Color(0xFFFFCE65), ring, at, style = Stroke(2.dp.toPx()))
                    if (air.twoHands && air.confirmationReady) {
                        val dot = Offset(at.x + ring, at.y - ring)
                        drawCircle(Color(0xFF101326), 4.dp.toPx(), dot)
                        drawCircle(Color(0xFF51FFAB), 3.dp.toPx(), dot)
                    }
                }
                val level = air.progress
                if (level > 0f) {
                    val outer = r + (if (air.locked) 9 else 5).dp.toPx()
                    val start = Offset(at.x - outer, at.y - outer)
                    val extent = Size(outer * 2f, outer * 2f)
                    drawArc(Color(0xCC101326), 0f, 360f, false, start, extent, style = Stroke(4.dp.toPx()))
                    drawArc(if (level >= 1f) Color(0xFFFFD897) else Color(0xFF81F8E1),
                        -90f, level * 360f, false, start, extent, style = Stroke(2.dp.toPx()))
                }
                return@Canvas
            }
            if (c.cancelled || c.panel == Panel.EXIT) return@Canvas
            val preview = if (interactive && mode != Mode.PAD && !c.pressing) c.hover else null
            val target = preview ?: (if (mode != Mode.VIEW) c.aim else null) ?: stream.pointer ?: return@Canvas
            val point = viewport.screen(target, pan)
            val at = Offset(point.x, point.y)
            if (mode == Mode.PRECISE && c.pressing && interactive) {
                stream.picture?.let { loupe(it, viewport, target, at) }
            }
            if (c.reticle == Reticle.OFF) return@Canvas
            val tint = when {
                c.pressing -> Color(0xFFFFD897)
                preview != null -> Color.White
                else -> Color(0xFF72FFDA)
            }
            val r = c.reticle.diameter.dp.toPx() * .5f
            drawCircle(Color(0xDD0A1020), r, at, style = Stroke(2.5.dp.toPx()))
            drawCircle(tint, r, at, style = Stroke(1.25.dp.toPx()))
            drawCircle(Color.Black, 1.5.dp.toPx(), at)
            drawCircle(tint, .85.dp.toPx(), at)
        }
        // A passive badge shows local recognition even when looking far from the status bar.
        val action = air?.feedbackPoint
        if (action != null && air.feedback.isNotEmpty()) {
            val p = viewport.screen(action, pan)
            Box(Modifier.offset {
                val w = 144.dp.roundToPx()
                val h = 40.dp.roundToPx()
                val gap = 24.dp.roundToPx()
                val top = if (p.y > h + gap) p.y.roundToInt() - h - gap else p.y.roundToInt() + gap
                IntOffset((p.x.roundToInt() - w / 2).coerceIn(0, (area.width - w).coerceAtLeast(0)),
                    top.coerceIn(0, (area.height - h).coerceAtLeast(0)))
            }.size(144.dp, 40.dp).background(Color(0xF0101931), CircleShape), contentAlignment = Alignment.Center) {
                Label(air.feedback, 17, if (air.live) Color(0xFF79EBCC) else Color(0xFFE1D8FF), true)
            }
        }
    }
}

// Offset loupe, drawn from the current frame without decoding another image.
// Its crosshair remains visible during a precision hold even with the idle ring off.
private fun DrawScope.loupe(image: ImageBitmap, view: DesktopViewport, target: DesktopPoint, at: Offset) {
    val margin = 8.dp.toPx()
    val halfWidth = minOf(106.dp.toPx(), size.width * .44f)
    val halfHeight = minOf(66.dp.toPx(), size.height * .2f)
    if (halfWidth + margin >= size.width / 2f || halfHeight <= margin) return
    val x = at.x.coerceIn(halfWidth + margin, size.width - halfWidth - margin)
    val gap = minOf(34.dp.toPx(), size.height * .05f)
    val y = if (at.y > 2 * halfHeight + gap + margin) at.y - halfHeight - gap
        else at.y + halfHeight + gap
    val p = Offset(x, y)
    val frame = Size(halfWidth * 2f, halfHeight * 2f)
    val topLeft = Offset(x - halfWidth, y - halfHeight)
    val corners = CornerRadius(16.dp.toPx())
    val path = Path().apply { addRoundRect(RoundRect(Rect(topLeft, frame), corners)) }
    val accent = Color(0xFF80F2D5)
    drawRoundRect(Color(0xFF101326), topLeft, frame, corners)
    clipPath(path) {
        translate(x - target.x * view.drawnWidth * 3f, y - target.y * view.drawnHeight * 3f) {
            scale(view.drawnWidth * 3f / image.width, view.drawnHeight * 3f / image.height, Offset.Zero) {
                drawImage(image)
            }
        }
        drawCircle(Color(0xEE101326), 8.dp.toPx(), p, style = Stroke(3.5.dp.toPx()))
        drawCircle(accent, 8.dp.toPx(), p, style = Stroke(1.8.dp.toPx()))
        drawCircle(Color.Black, 2.dp.toPx(), p)
        drawCircle(accent, 1.2.dp.toPx(), p)
    }
    drawRoundRect(Color(0xE6121631), topLeft, frame, corners, style = Stroke(5.dp.toPx()))
    drawRoundRect(accent, topLeft, frame, corners, style = Stroke(2.dp.toPx()))
}

@Composable
private fun DesktopStatus(c: Controls) {
    val s = c.stream
    c.air?.let { air ->
        val title = when {
            air.error.isNotEmpty() -> "手势不可用"
            air.live -> "正在控制电脑"
            else -> "本地预演"
        }
        val help = when {
            air.error.isNotEmpty() -> air.error
            air.notice.isNotEmpty() -> air.notice
            else -> air.hint
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Label("$title   ·   $help", 17, if (air.live) Color(0xFF79EBCC) else Color(0xFFE1D8FF), true)
            if (air.started) {
                val note = when {
                    !s.allowed -> "电脑未授权，仅演练手势"
                    !air.live -> "练习时不会操作电脑，瞄准成功后可开启控制"
                    else -> "主手张掌左划下一标签，右划上一标签，上下划滚动"
                }
                val hand = if (air.right) "右手" else "左手"
                val method = if (air.relative) "平移" else "指向"
                val confirm = when {
                    !air.twoHands -> "前戳单击"
                    air.confirmationReady -> if (air.right) "绿点亮 · 左手握拳" else "绿点亮 · 右手握拳"
                    else -> if (air.right) "左手张开等绿点" else "右手张开等绿点"
                }
                val detail = when {
                    air.twoHands -> (if (!s.allowed) "只读 · " else "") + "失锁 ${air.lockDrops} · 同毫秒跳过 ${air.sameTick}" +
                        if (air.lastBreak.isEmpty()) "" else " · 最近波动 ${air.lastBreak}"
                    else -> note
                }
                Label("$hand$method · $confirm    |    $detail    |    单击 ${air.taps} 次 · 切页 ${air.switches} 次", 15, Color(0xFFBFC4E5))
            }
        }
        return
    }
    if (c.panel == Panel.STATS) {
        var report by remember { mutableStateOf("正在测量…") }
        LaunchedEffect(s) {
            s.meter.reset()
            while (true) {
                delay(1000)
                report = s.meter.sample()
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            report.lines().forEachIndexed { row, line ->
                Label(line, 16, if (row == 0) Color(0xFFF4F3FF) else Color(0xFFC2C8E6))
            }
        }
        return
    }
    val status = when {
        c.panel == Panel.EXIT -> "确认退出后将断开本次共享"
        s.paused -> "已暂停"
        !s.allowed -> "只读 · 电脑未授权鼠标"
        c.mode == Mode.VIEW -> if (c.zoomed) "观看 · 可拖动画面" else "已授权 · 观看"
        c.mode == Mode.PRECISE && c.cancelled -> "精点 · 已取消，松开后重新定位"
        c.mode == Mode.PRECISE && c.adjusting -> "精点 · 轻移微调，松开单击"
        c.mode == Mode.PRECISE && c.pressing -> "精点 · 已锁定，松开单击，大幅移开取消"
        c.mode == Mode.PRECISE -> "精点 · 短捏单击，长捏后轻移微调"
        c.reticle == Reticle.OFF -> c.mode.title + " · 光标已关"
        c.mode == Mode.PAD -> "触控板 · 滑动定位"
        c.pressing -> "直控 · 捏合中"
        c.hover != null -> "直控 · 悬停预览"
        c.aim != null -> "直控 · 上次落点"
        else -> "直控 · 捏合定位"
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(if (s.paused) Color(0xFFFFD897) else Color(0xFF79EBCC), CircleShape))
        Label(status, 16, Color(0xFFD3D7F5))
    }
}

@Composable
private fun SideTools(c: Controls, onStop: () -> Unit) {
    val s = c.stream
    Column(Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        when (c.panel) {
            Panel.CLOSED -> {
                if (s.paused) Command("继续", true) { s.togglePause() }
                Command("工具") { c.panel = Panel.TOOLS }
            }
            Panel.TOOLS -> {
                Command("收起") { c.panel = Panel.CLOSED }
                if (s.allowed && !s.paused) {
                    Mode.entries.forEach { mode ->
                        Command(mode.title, c.mode == mode) { c.select(mode) }
                    }
                    if (c.mode != Mode.VIEW) Command("鼠标操作") { c.panel = Panel.MOUSE }
                }
                if (!s.paused) Command("空间手势") {
                    c.select(Mode.VIEW)
                    c.zoomed = false
                    c.panel = Panel.AIR
                    c.air = AirSession(s)
                }
                Command("显示设置") { c.panel = Panel.DISPLAY }
                Command(if (s.paused) "继续" else "暂停") { s.togglePause() }
                Spacer(Modifier.height(10.dp))
                Command("退出") {
                    s.release()
                    c.panel = Panel.EXIT
                }
            }
            Panel.AIR -> {
                val air = c.air ?: return@Column
                Label("空间手势", 18, bold = true)
                if (air.started) {
                    Command(if (air.live) "停止控制" else "控制电脑", true,
                        enabled = air.live || (air.ready && s.allowed && !s.paused)) {
                        air.setControl(!air.live)
                    }
                    if (!air.live) {
                        Command(if (air.twoHands) "改单手前戳" else "改副手握拳") {
                            air.twoHands = !air.twoHands
                            air.reset()
                        }
                        Command(if (air.right) "换左手" else "换右手") {
                            air.right = !air.right
                            air.reset()
                        }
                        Command(if (air.relative) "指向瞄准" else "平移瞄准") {
                            air.relative = !air.relative
                            air.reset()
                        }
                        if (air.relative) Command("重新居中") { air.reset() }
                    }
                    Spacer(Modifier.height(18.dp))
                }
                if (air.error.isNotEmpty() && !air.closing) {
                    Command("重试追踪") { c.air = AirSession(s) }
                }
                if (s.allowed && !s.paused) Command("切到精点") {
                    air.stop()
                    c.air = null
                    c.select(Mode.PRECISE)
                    c.panel = Panel.CLOSED
                }
                Command("普通模式") {
                    air.stop()
                    c.air = null
                    c.panel = Panel.TOOLS
                }
            }
            Panel.DISPLAY -> {
                Command("返回工具") { c.panel = Panel.TOOLS }
                Command(if (c.zoomed) "还原" else "放大 2×", c.zoomed) { c.zoomed = !c.zoomed }
                Command("光标 · " + c.reticle.title) {
                    c.reticle = Reticle.entries[(c.reticle.ordinal + 1) % Reticle.entries.size]
                }
                Command("画质 · " + listOf("流畅", "均衡", "清晰")[s.quality]) { s.changeQuality() }
                Command("性能统计", enabled = !s.paused) { c.panel = Panel.STATS }
                Command("收起") { c.panel = Panel.CLOSED }
            }
            Panel.MOUSE, Panel.STATS -> {
                val stats = c.panel == Panel.STATS
                Command(if (stats) "返回设置" else "返回工具") {
                    c.panel = if (stats) Panel.DISPLAY else Panel.TOOLS
                }
                if (s.allowed && !s.paused && c.mode != Mode.VIEW) {
                    val ready = !c.pressing && (c.aim != null || s.pointer != null)
                    if (!stats) {
                        Command("双击", enabled = ready) { c.action(7) }
                        Command("右键", enabled = ready) { c.action(8) }
                    }
                    Command("上滚", enabled = ready) { c.action(11) }
                    Command("下滚", enabled = ready) { c.action(12) }
                }
                Command("收起") { c.panel = Panel.CLOSED }
            }
            Panel.EXIT -> {
                Label("结束共享？", 18)
                Command("取消", true) { c.panel = Panel.TOOLS }
                Spacer(Modifier.height(32.dp))
                Command("确认退出", onClick = onStop)
            }
        }
    }
}
