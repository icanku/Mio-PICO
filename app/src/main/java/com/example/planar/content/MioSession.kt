package com.example.planar.content

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalWindowInfo
import com.example.planar.BuildConfig
import kotlinx.coroutines.*
import java.io.IOException
import kotlinx.coroutines.flow.first

// All session mutations are on the UI thread. Only the blocking HTTP call leaves it.
internal class MioSession {
    var ip by mutableStateOf("")
    var code by mutableStateOf("")
    var data by mutableStateOf(MioState.demo())
    var demo by mutableStateOf(false)
    var api by mutableStateOf<MioApi?>(null)
        private set
    var connected by mutableStateOf(false)
    var notice by mutableStateOf("")
    var cooldown by mutableIntStateOf(0)
    var pending by mutableStateOf<Action?>(null)
    var confirming by mutableStateOf<Long?>(null)
    var connecting by mutableStateOf(false)
    val locked get() = !demo && (!connected || pending != null)

    fun pair() {
        if (cooldown > 0 || connecting) return
        notice = when {
            !BuildConfig.DEBUG -> "当前版本仅支持离线预览"
            !privateIp(ip) -> "请输入电脑的局域网 IPv4 地址，例如 192.168.1.23"
            !code.matches(Regex("[0-9]{6}")) -> "请输入完整的六位配对码"
            else -> ""
        }
        if (notice.isNotEmpty()) return
        connecting = true
        api = MioApi(ip, code)
        code = ""
    }

    fun leave(message: String = "") {
        api = null
        connecting = false
        connected = false
        code = ""
        pending = null
        confirming = null
        demo = false
        data = MioState.demo()
        notice = message
    }

    fun send(type: String, value: String = "") {
        if (locked) return
        if (type == "save" && (confirming != data.revision || data.phase != Phase.READY)) return
        confirming = null
        notice = ""
        if (demo) {
            data = when(type) {
                "make" -> data.make()
                "select" -> data.select(value)
                "move" -> data.swap()
                "reset" -> data.reset()
                "back" -> data.back()
                else -> data
            }
        } else pending = Action(data.revision, type, value)
    }

    suspend fun run(client: MioApi, focused: () -> Boolean) {
        var failures = 0
        while (api === client) {
            if (!focused() && !connecting && pending == null) {
                delay(400)
                continue
            }
            val action = pending
            try {
                val next = withContext(Dispatchers.IO) { client.request(action) }
                if (api !== client) return
                if (action == null && pending != null) continue
                if (confirming != null && next.revision != confirming) {
                    confirming = null
                    notice = "电脑端已更新，请重新核对文件"
                }
                if (next.phase == Phase.SAVED || action != null) notice = ""
                data = next
                pending = null
                connected = true
                connecting = false
                failures = 0
            } catch (e: IOException) {
                if (api !== client) return
                pending = null
                confirming = null
                connected = false
                val status = (e as? ApiFailure)?.status
                when (status) {
                    401 -> leave("配对码错误或已失效，请查看电脑启动窗口")
                    429 -> { cooldown = 60; leave("尝试过多，请稍后重新配对") }
                    403, 404, 0 -> leave("服务地址或协议不匹配，请核对电脑 IP 和 8787 端口")
                    409 -> notice = "另一端已操作，请重新核对文件"
                    400, 413, 415 -> notice = "操作未执行，请核对文件状态（$status）"
                    500 -> notice = "电脑处理失败，请检查 results 目录和服务"
                    else -> {
                        if (connecting) leave("无法连接，请检查 Wi-Fi、IP 和电脑上的 Start.cmd")
                        else {
                            notice = if (action?.type == "save" || notice.contains("保存结果"))
                                "保存结果待核对，请查看电脑 results 目录" else "连接中断，正在重试"
                            delay(1000L shl failures.coerceAtMost(3))
                            failures++
                        }
                    }
                }
                if (api !== client) return
                if (action == null && status != null) delay(2000)
                continue // Always read the current state first. Never replay a POST.
            }
            if (notice == "连接中断，正在重试") notice = "已重新连接，请核对当前文件"
            withTimeoutOrNull(750) {
                snapshotFlow { pending }.first { it != null }
            }
        }
    }
}

@Composable
internal fun rememberSession(): MioSession {
    val session = remember { MioSession() }
    val window = LocalWindowInfo.current
    val api = session.api
    LaunchedEffect(api) { if (api != null) session.run(api) { window.isWindowFocused } }
    LaunchedEffect(session.cooldown > 0) {
        while (session.cooldown > 0) { delay(1000); session.cooldown-- }
    }
    return session
}
