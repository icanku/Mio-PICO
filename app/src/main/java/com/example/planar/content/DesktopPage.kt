package com.example.planar.content

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import java.io.IOException
import kotlin.concurrent.thread
import javax.net.ssl.SSLHandshakeException

@Composable
internal fun DesktopPage(initialIp: String, onExit: () -> Unit) {
    var ip by remember { mutableStateOf(initialIp) }
    var digits by remember { mutableStateOf("") }
    var stream by remember { mutableStateOf<DesktopStream?>(null) }
    var status by remember { mutableStateOf("") }
    val active = stream
    if (active != null) {
        DisposableEffect(active) {
            onDispose {
                // Interrupt blocking handshake/approval reads without closing TLS on the UI thread.
                thread(isDaemon = true, name = "Mio-stop") { runCatching { active.link.close() } }
            }
        }
        LaunchedEffect(active) {
            try {
                active.run()
            } catch (e: IOException) {
                if (active === stream) {
                    status = when {
                        e.message == "version" -> "请在电脑上启动 V0.5 桌面助手"
                        e.message == "header" || e.message == "image" -> "收到无效画面，请重启 V0.5 桌面助手"
                        e is SSLHandshakeException -> "无法验证电脑，请核对桌面连接码和设备时间"
                        active.size != IntSize.Zero -> "共享已结束，请重新连接"
                        active.message.contains("核对码") -> "电脑未允许共享或连接已断开"
                        else -> "连接失败，请检查电脑 IP、Wi-Fi 和共享助手"
                    }
                    stream = null
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF101326)), contentAlignment = Alignment.Center) {
        when {
            active == null -> {
                Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .background(Color(0xFF20233D), RoundedCornerShape(26.dp)).padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label("Mio   /   空间桌面     V0.5.7", 28, bold = true)
                    Text("在电脑上运行 V0.5 的 StartDesktop.cmd，输入电脑地址和桌面连接码。", color = Color(0xFFC9BDFF), fontSize = 17.sp)
                    Label("电脑 IP 地址", 17)
                    TextField(ip, { ip = it.trim().take(15) }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("192.168.1.23") }, singleLine = true)
                    Label("桌面连接码 · 12 位", 17)
                    TextField(digits, { digits = it.filter { c -> c in '0'..'9' }.take(12) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation())
                    Text(status.ifEmpty { "加密连接 · 默认只读 · 无音频" }, color = Color(0xFFFFD9A2), fontSize = 17.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Command("返回", onClick = onExit)
                        Command("请求共享", true) {
                            if (!privateIp(ip) || digits.length != 12) status = "请填写局域网 IP 和 12 位桌面连接码"
                            else {
                                status = ""
                                stream = DesktopStream(DesktopLink(ip, digits))
                                digits = ""
                            }
                        }
                    }
                }
            }
            active.size == IntSize.Zero -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Text(active.message, color = Color.White, fontSize = 25.sp)
                    Command("取消连接") { stream = null }
                }
            }
            else -> key(active) { DesktopSurface(active) { stream = null } }
        }
    }
}
