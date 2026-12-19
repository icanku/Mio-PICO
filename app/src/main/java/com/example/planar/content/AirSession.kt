package com.example.planar.content

import android.content.pm.PackageManager
import android.os.SystemClock
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hand.HandTrackingData
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.containers.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal const val AIR_STAGE = "MioHandStage"
private const val HAND_PERMISSION = "com.picovr.permission.HAND_TRACKING"
private val stageActive = MutableStateFlow(false)
private val stageFocused = MutableStateFlow(false)

// The desktop stays in its existing Planar WindowContainer. The Stage is transparent
// and exists only while the user has opted into hand tracking in Mixed Full Space.
@Composable
internal fun AirStage() {
    val state = LocalSpatialContainerStateManager.current
    val visible = state.isOnstage.value
    val focused = state.isFocused.value
    SideEffect {
        stageActive.value = visible
        stageFocused.value = visible && focused
    }
    DisposableEffect(Unit) {
        onDispose {
            stageFocused.value = false
            stageActive.value = false
        }
    }
}

internal class HandFrame(val data: HandTrackingData, val at: Long)

internal class AirSession(private val stream: DesktopStream) {
    var error by mutableStateOf("")
    var started by mutableStateOf(false)
    var live by mutableStateOf(false)
        private set
    var right by mutableStateOf(true)
    var twoHands by mutableStateOf(true)
    var confirmationReady by mutableStateOf(false)
    var lastBreak by mutableStateOf("")
    var sameTick by mutableIntStateOf(0)
    var lockDrops by mutableIntStateOf(0)
    var locked by mutableStateOf(false)
    var relative by mutableStateOf(true)
    var closing by mutableStateOf(false)
    var ready by mutableStateOf(false)
    var hint by mutableStateOf("正在打开手势空间…")
    var notice by mutableStateOf("")
    var cursor by mutableStateOf<DesktopPoint?>(null)
    var progress by mutableFloatStateOf(0f)
    var feedback by mutableStateOf("")
    var feedbackPoint by mutableStateOf<DesktopPoint?>(null)
    var taps by mutableIntStateOf(0)
    var switches by mutableIntStateOf(0)
    fun clearNotice() {
        notice = ""
        feedback = ""
        feedbackPoint = null
    }
    var frame by mutableStateOf<HandFrame?>(null)
    var motion by mutableStateOf(AirMotion(twoHands))
    var anchor: AirPoint? = null
    var lastFrame: HandFrame? = null
    var lastNotice = 0L
    private var acceptAfter = 0L
    var lastSeen = 0L
    fun accepting(at: Long) = started && at >= acceptAfter && stageActive.value && error.isEmpty()

    var foreground: () -> Boolean = { false }
    fun canSend() = foreground() && stream.allowed && !stream.paused && stream.fresh()
    fun enforceLimits(now: Long): Boolean {
        if (live && (!canSend() || now - lastSeen > 1600)) {
            setControl(false)
            hint = "控制已暂停，请重新瞄准"
            return false
        }
        return true
    }

    fun reset() {
        lastBreak = ""
        sameTick = 0
        lockDrops = 0
        motion = AirMotion(twoHands)
        cursor = null
        ready = false
        anchor = null
        clearNotice()
        confirmationReady = false
        locked = false
        progress = 0f
        taps = 0
        switches = 0
        frame = null
        lastFrame = null
        lastSeen = SystemClock.elapsedRealtime()
        acceptAfter = lastSeen + 350L
        hint = "伸出" + (if (right) "右" else "左") + "手食指，其他手指收拢"
    }

    fun setControl(control: Boolean) {
        if (control && (!ready || !canSend() || !started || !stageActive.value)) {
            hint = "请保持窗口在前台并重新瞄准"
            return
        }
        val calibration = anchor
        live = control
        stream.stopGestures()
        reset()
        anchor = calibration
    }

    fun stop(message: String = "") {
        started = false
        setControl(false)
        error = message
    }

    fun event(at: Long, result: AirResult) {
        if (!accepting(at) || !enforceLimits(SystemClock.elapsedRealtime())) return
        if (locked && result.op != 6) {
            if (motion.interruption.isNotEmpty()) lastBreak = motion.interruption
            if (!result.locked) lockDrops++
        }
        cursor = result.point
        hint = result.hint
        locked = result.locked
        confirmationReady = locked && motion.confirmationReady
        progress = result.progress
        if (result.reason != null && (feedback.isEmpty() || at - lastNotice > 550)) {
            notice = result.reason
            lastNotice = at
        }
        if (result.op == 5) ready = true
        if (result.op in 11..12 && !ready) {
            hint = "请先用食指指向滚动区域"
            return
        }
        val point = result.point ?: return
        if (result.op == 0) return
        if (live) {
            if (!canSend()) return
            stream.mouse(result.op, point)
        }
        if (result.op > 5) {
            if (result.op == 6) taps++
            if (result.op == 14 || result.op == 15) switches++
            notice = (if (live) "已请求 · " else "预演 · ") + result.hint
            feedback = when (result.op) {
                6 -> "单击  $taps"
                14 -> "→  上一标签"
                15 -> "←  下一标签"
                else -> result.hint
            }
            feedbackPoint = point
            lastNotice = at
        }
    }

    fun missing(at: Long, message: String) {
        val held = if (locked) motion.missing(at) else null
        if (held == null) lost(message, "主手丢失")
        else {
            event(at, held)
            lastBreak = "主手丢失"
        }
    }

    fun lost(message: String, reason: String = "追踪中断") {
        if (locked) {
            lastBreak = reason
            lockDrops++
        }
        motion.lost()
        confirmationReady = false
        locked = false
        progress = 0f
        ready = false
        cursor = null
        hint = message
    }
}

private tailrec fun Context.registryOwner(): ActivityResultRegistryOwner? = when (this) {
    is ActivityResultRegistryOwner -> this
    is ContextWrapper -> baseContext.registryOwner()
    else -> null
}

@Composable
internal fun AirRuntime(session: AirSession) {
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val state = LocalSpatialContainerStateManager.current
    val onstage = state.isOnstage
    LaunchedEffect(session) {
        session.foreground = {
            onstage.value && stageActive.value && (state.isFocused.value || stageFocused.value)
        }
        var step = "手部权限"
        var opening = false
        var tracker: HandTrackingProvider? = null
        try {
            if (context.checkSelfPermission(HAND_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
                val owner = context.registryOwner()
                if (owner == null) {
                    session.stop("请在系统设置中允许 Mio 追踪手部，然后重新进入")
                    return@LaunchedEffect
                }
                session.hint = "请在头显允许手部追踪"
                val permission = CompletableDeferred<Boolean>()
                val request = owner.activityResultRegistry.register(
                    "mio-hands-" + SystemClock.elapsedRealtimeNanos(),
                    ActivityResultContracts.RequestPermission()
                ) { granted -> permission.complete(granted) }
                val approved = try {
                    request.launch(HAND_PERMISSION)
                    permission.await()
                } finally { request.unregister() }
                if (!approved) {
                    session.stop("未授权手部追踪，可返回普通模式")
                    return@LaunchedEffect
                }
            }
            session.hint = "正在进入混合透视空间…"
            step = "进入全空间"
            opening = true
            val result = withTimeout(12000) { navigator.openStage(AIR_STAGE, StageStyle.Mixed) }
            if (result !is OpenStageResult.Allowed) {
                opening = false
                session.stop("未能进入全空间，请关闭其他沉浸应用后重试")
                return@LaunchedEffect
            }
            withTimeout(6500) { stageActive.first { it } }
            step = "启动手部追踪"
            val hand = HandTrackingProvider()
            tracker = hand
            session.hint = "正在启动手部追踪…"
            withTimeout(5000) { hand.start() }
            withTimeout(5000) {
                while (hand.state != DataProvider.State.STARTED) {
                    when (hand.supportState) {
                        DataProvider.SupportState.WITHOUT_PERMISSION -> error("permission")
                        DataProvider.SupportState.DEVICE_NOT_SUPPORTED -> error("unsupported")
                        else -> delay(100)
                    }
                }
            }
            step = "读取手部数据"
            session.reset()
            session.started = true
            coroutineScope {
                launch {
                    hand.dataFlow.conflate().collect { data ->
                        if (stageActive.value && onstage.value && session.started) {
                            session.frame = HandFrame(data, SystemClock.elapsedRealtime())
                        }
                    }
                }
                while (isActive) {
                    delay(100)
                    val now = SystemClock.elapsedRealtime()
                    if (!stageActive.value || !onstage.value) error("closed")
                    if (hand.state != DataProvider.State.STARTED) error("stopped")
                    if (session.notice.isNotEmpty() && now - session.lastNotice > 950) session.clearNotice()
                    session.enforceLimits(now)
                    if (now - (session.lastFrame?.at ?: session.lastSeen) > 450) {
                        val latest = session.frame
                        session.lost(when {
                            latest == null -> "未收到追踪数据 · 请检查系统手部追踪开关"
                            now - latest.at > 450 -> "手部数据中断 · 请将手移回视野"
                            else -> "已收到追踪数据 · 等待窗口坐标就绪"
                        })
                    }
                    if (session.error.isNotEmpty()) error("mapping")
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            val reason = when (e.message) {
                "permission" -> "请检查手部追踪权限"
                "unsupported" -> "此设备暂不支持手部追踪"
                "closed" -> "手势空间已关闭"
                "stopped" -> "手部追踪已停止"
                "mapping" -> session.error
                else -> when (e) {
                    is TimeoutCancellationException -> "$step 超时 · 请重试"
                    is SecurityException -> "请在系统设置允许 Mio 追踪手部"
                    else -> "$step 失败 · ${e.javaClass.simpleName}"
                }
            }
            session.stop(reason)
        } finally {
            session.closing = true
            session.foreground = { false }
            session.started = false
            if (session.live) session.setControl(false)
            runCatching { tracker?.stop() }
            if (opening) {
                withContext(NonCancellable) { runCatching { withTimeout(3000) { navigator.closeStage() } } }
            }
            session.closing = false
        }
    }
}
