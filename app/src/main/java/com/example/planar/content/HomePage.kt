package com.example.planar.content

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation

private val ink = Color(0xFFF4F3FF)
private val muted = Color(0xFFB4B8D6)
private val lilac = Color(0xFFC9BDFF)
private val mint = Color(0xFF79EBCC)
private val line = Color(0x20FFFFFF)
private val round = RoundedCornerShape(26.dp)
private val days = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

@Composable
internal fun Label(value: String, size: Int, color: Color = ink, bold: Boolean = false, modifier: Modifier = Modifier) {
    Text(value, modifier = modifier, color = color, fontSize = size.sp, lineHeight = (size + 7).sp,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Command(title: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(32.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) lilac else Color(0xFF30334F),
            contentColor = if (primary) Color(0xFF211942) else ink
        )
    ) { Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun HomePage() {
    val session = rememberSession()
    var desktop by remember { mutableStateOf(false) }
    if (desktop) {
        DesktopPage(session.ip) { desktop = false }
        return
    }
    val state = session.data
    val ready = state.phase != Phase.PREVIEW
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.linearGradient(
        listOf(Color(0xFF302A57), Color(0xFF101326), Color(0xFF1A2443))
    ))) {
        val narrow = maxWidth < 820.dp
        val tiny = maxWidth < 530.dp
        val panelHeight = if (narrow) 405.dp else (maxHeight - 234.dp).coerceIn(397.dp, 720.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = if (narrow) 16.dp else 32.dp, vertical = 22.dp)) {
            if (!session.demo && (session.api == null || session.connecting)) {
                Pairing(session, tiny) { desktop = true }
                return@Column
            }
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(if (tiny) 34.dp else 50.dp)) {
                    listOf(-42f, 42f).forEach { angle ->
                        rotate(angle) {
                            drawOval(if (angle < 0) Color(0xFF8DE9F1) else lilac,
                                Offset(size.width * .06f, size.height * .30f),
                                Size(size.width * .88f, size.height * .4f), style = Stroke(3.dp.toPx()))
                        }
                    }
                    drawCircle(ink, size.width * .075f)
                }
                Label("Mio", 30, bold = true, modifier = Modifier.padding(start = 8.dp))
                if (!tiny) {
                    Box(Modifier.padding(horizontal = 18.dp).size(1.dp, 24.dp).background(line))
                    Label("数据工作台", 20, muted)
                }
                Spacer(Modifier.weight(1f))
                if (!tiny) {
                    Command("空间桌面") { desktop = true }
                    Spacer(Modifier.width(12.dp))
                }
                Box(Modifier.size(9.dp).background(if (session.connected) mint else Color(0xFFFFC97A), round))
                Label(when {
                    session.demo -> "离线样例"
                    session.connected -> "已连接电脑"
                    else -> "正在重连"
                }, 16, muted, modifier = Modifier.padding(start = 7.dp, end = 12.dp))
                if (!tiny) Command("重置", enabled = !session.locked) { session.send("reset") }
                Spacer(Modifier.width(8.dp))
                Command(if (session.demo) "去连接" else "断开") { session.leave() }
            }
            if (tiny) Row {
                Command("重置", enabled = !session.locked) { session.send("reset") }
                Command("空间桌面") { desktop = true }
            }
            Spacer(Modifier.height(14.dp))
            val picker: @Composable (Modifier) -> Unit = { mod ->
                FilePicker(state, mod.height(panelHeight), session.demo, !session.locked) {
                    if (it != state.selected) session.send("select", it)
                }
            }
            val output: @Composable (Modifier) -> Unit = { mod ->
                Output(state.file, ready, mod.height(panelHeight))
            }
            if (narrow) {
                if (state.chartLeft) output(Modifier.fillMaxWidth()) else picker(Modifier.fillMaxWidth())
                Spacer(Modifier.height(18.dp))
                if (state.chartLeft) picker(Modifier.fillMaxWidth()) else output(Modifier.fillMaxWidth())
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    if (state.chartLeft) output(Modifier.weight(1f))
                    picker(Modifier.width(310.dp))
                    if (!state.chartLeft) output(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(12.dp))
            val hint = when {
                session.pending != null -> "正在同步…"
                !ready -> "选好文件后，交给 Mio 生成柱状图"
                session.demo -> "本地预览 · 未写入电脑"
                state.phase == Phase.SAVED -> "已保存到电脑"
                session.confirming != null -> "确认将图表写入电脑？"
                else -> "核对图表后可保存到电脑"
            }
            val detail = when {
                session.notice.isNotEmpty() -> session.notice
                state.phase == Phase.SAVED -> "results / " + state.savedName
                session.confirming != null -> state.file.name + "   →   results / SVG"
                else -> ""
            }
            if (detail.isNotEmpty()) Text(detail, fontSize = 16.sp,
                color = if (session.notice.isNotEmpty()) Color(0xFFFFCE90) else mint)
            if (narrow) Label(hint, 16, muted)
            Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                if (!narrow) {
                    Label("✦", 24, lilac)
                    Label(hint, 17, muted, modifier = Modifier.weight(1f))
                }
                if (session.confirming != null) {
                    Command("取消") { session.confirming = null }
                    Command("确认保存", true, !session.locked) { session.send("save") }
                } else if (ready) {
                    Command("交换位置", enabled = !session.locked) {
                        session.send("move", if (state.chartLeft) "right" else "left")
                    }
                    if (session.demo) Command("返回数据", true) { session.send("back") }
                    else if (state.phase == Phase.READY) Command("保存到电脑", true, !session.locked) {
                        session.notice = ""
                        session.confirming = state.revision
                    }
                } else Command("交给 Mio 制图", true, !session.locked) { session.send("make") }
            }
        }
    }
}

@Composable
private fun FilePicker(state: MioState, modifier: Modifier, demo: Boolean, enabled: Boolean, onSelect: (String) -> Unit) {
    Column(modifier.background(Color(0xEE22253F), round).border(1.dp, line, round).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(if (demo) "样例文件" else "电脑文件", 21, bold = true, modifier = Modifier.weight(1f))
            Label(state.files.size.toString().padStart(2, '0'), 16, lilac)
        }
        state.files.forEach { file ->
            val active = file.id == state.selected
            val shape = RoundedCornerShape(17.dp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().height(82.dp).clip(shape)
                .background(if (active) Color(0xFF433F69) else Color(0xFF2C304B))
                .border(1.dp, if (active) lilac else line, shape)
                .semantics { selected = active }
                .clickable(enabled = enabled, role = Role.Button) { onSelect(file.id) }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(Color(0x24C9BDFF), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(20.dp, 23.dp)) {
                        drawRect(lilac, style = Stroke(1.6.dp.toPx()))
                        for (i in 1..3) drawLine(lilac, Offset(size.width*.2f, size.height*i/4),
                            Offset(size.width*.8f, size.height*i/4), 1.5.dp.toPx())
                    }
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Label(file.title, 18, bold = true)
                    Label("CSV  ·  7 天", 15, muted)
                }
                if (active) Label("✓", 23, lilac)
            }
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().height(1.dp).background(line))
        Spacer(Modifier.height(18.dp))
        Row {
            Label("所选数据", 17, muted, modifier = Modifier.weight(1f))
            Label(state.file.unit, 16, muted)
        }
        Spacer(Modifier.height(12.dp))
        Row {
            state.file.values.forEachIndexed { i, value ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Label(days[i], 15, muted)
                    Label(value.toString(), 18, bold = true)
                }
            }
        }
    }
}

@Composable
private fun Output(file: MioFile, ready: Boolean, modifier: Modifier) {
    Column(modifier.background(Color(0xEF171B30), round).border(1.dp, line, round).padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(file.title, 26, bold = true, modifier = Modifier.weight(1f))
            Label(if (ready) "柱状图" else "原始数据", 15, lilac,
                modifier = Modifier.border(1.dp, Color(0x66C9BDFF), round).padding(14.dp, 5.dp))
        }
        Spacer(Modifier.height(16.dp))
        if (ready) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compact = maxWidth < 380.dp
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Label("本周合计", 17, muted)
                        Label(file.total.toString(), 36, bold = true)
                        Label(file.unit, 17, muted)
                        if (!compact) {
                            Spacer(Modifier.weight(1f))
                            Peak(file)
                        }
                    }
                    if (compact) Peak(file)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                file.values.forEachIndexed { i, v ->
                    val peak = v == file.peak
                    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                            val height = (maxHeight - 34.dp) * (v.toFloat() / file.peak.coerceAtLeast(1))
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Label(v.toString(), 18, if (peak) mint else ink, true)
                                Spacer(Modifier.height(6.dp))
                                Box(Modifier.fillMaxWidth(.57f).height(height).background(
                                    Brush.verticalGradient(if (peak) listOf(mint, Color(0xFF299E95))
                                    else listOf(lilac, Color(0xFF6657CF))), RoundedCornerShape(9.dp, 9.dp, 0.dp, 0.dp)))
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(line))
                        Label(days[i], 16, muted, modifier = Modifier.padding(top = 9.dp))
                    }
                }
            }
        } else {
            file.values.forEachIndexed { i, v ->
                Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label(days[i], 17, muted, modifier = Modifier.width(52.dp))
                    Box(Modifier.weight(1f).height(10.dp).background(line, round)) {
                        Box(Modifier.fillMaxWidth(v.toFloat() / file.peak.coerceAtLeast(1)).height(10.dp)
                            .background(Brush.horizontalGradient(listOf(Color(0xFF9686FA),Color(0xFF80DFEF))), round))
                    }
                    Label("$v ${file.unit}", 17, modifier = Modifier.padding(start = 18.dp))
                }
            }
        }
    }
}

@Composable
private fun Peak(file: MioFile) {
    Label("${file.peakLabel}最高 · ${file.peak} ${file.unit}", 17, mint, true)
}

@Composable
private fun Pairing(session: MioSession, tiny: Boolean, desktop: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(if (tiny) 6.dp else 24.dp))
        Column(Modifier.widthIn(max = 610.dp).fillMaxWidth().background(Color(0xEE20233D), round)
            .border(1.dp, line, round).padding(if (tiny) 18.dp else 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Mio   /   数据工作台", 19, lilac, true, Modifier.weight(1f))
                Command("空间桌面", enabled = !session.connecting, onClick = desktop)
            }
            Label("连接电脑", 32, bold = true)
            Text("在电脑上打开 Start.cmd，让两台设备连入同一可信 Wi-Fi。", fontSize = 17.sp, color = muted)
            Label("电脑 IP 地址", 17)
            TextField(session.ip, { session.ip = it.trim().take(15) }, modifier = Modifier.fillMaxWidth(),
                enabled = !session.connecting, placeholder = { Text("192.168.1.23") }, singleLine = true)
            Label("六位配对码", 17)
            TextField(session.code, { session.code = it.filter { c -> c in '0'..'9' }.take(6) },
                modifier = Modifier.fillMaxWidth(), enabled = !session.connecting,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                placeholder = { Text("查看电脑启动窗口") }, singleLine = true)
            Text(session.notice.ifEmpty { "仅供样例联调 · HTTP 明文传输 · 端口 8787" }, fontSize = 16.sp,
                color = if (session.notice.isEmpty()) muted else Color(0xFFFFCC8A))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Command(if (session.connecting) "取消" else "离线预览") {
                    val offline = !session.connecting
                    session.leave()
                    session.demo = offline
                }
                Command(when {
                    session.cooldown > 0 -> "${session.cooldown} 秒"
                    session.connecting -> "连接中…"
                    else -> "连接电脑"
                }, true, !session.connecting && session.cooldown == 0) { session.pair() }
            }
        }
    }
}
