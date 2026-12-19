package com.example.planar.content

import kotlin.math.roundToInt

// Called under DesktopMeter's lock. Retain only counts and durations, never frame data.
internal class DesktopStats(private val originNs: Long) {
    private var startNs = originNs
    private var lastPing = 0L
    private var lastEchoNs = 0L
    private var bytes = 0L
    private var received = 0
    private var decoded = 0
    private var drawn = 0
    private var capture = 0L
    private var resize = 0L
    private var jpeg = 0L
    private var wait = 0L
    private var decode = 0L

    // Ten complete one-second buckets plus the current unfinished second. Base these on
    // draw time, not the statistics panel's refresh cadence. Empty seconds count as 0 FPS.
    private val perSecond = IntArray(11)
    private val stamp = LongArray(perSecond.size) { -1L }

    fun received(nowNs: Long, p: DesktopLink.Packet) {
        if (p.ping != lastPing && p.ping != 0L && p.ping in originNs..nowNs) {
            lastPing = p.ping
            lastEchoNs = nowNs
        }
        if (p.bytes.isEmpty()) return
        received++
        bytes += p.bytes.size
        capture += p.captureUs
        resize += p.resizeUs
        jpeg += p.jpegUs
        wait += p.waitUs
    }

    fun decoded(durationNs: Long) {
        decoded++
        decode += durationNs / 1000
    }

    fun submitted(nowNs: Long) {
        drawn++
        val second = (nowNs - originNs) / 1_000_000_000L
        val i = (second % perSecond.size).toInt()
        if (stamp[i] != second) {
            stamp[i] = second
            perSecond[i] = 0
        }
        perSecond[i]++
    }

    private fun drawRange(nowNs: Long): String {
        val end = (nowNs - originNs) / 1_000_000_000L
        val count = minOf(end, perSecond.size - 1L)
        if (count < 2) return ""
        var low = Int.MAX_VALUE
        var high = 0
        for (second in end - count until end) {
            val i = (second % perSecond.size).toInt()
            val fps = if (stamp[i] == second) perSecond[i] else 0
            low = minOf(low, fps)
            high = maxOf(high, fps)
        }
        return "（近 $count 秒 $low–$high）"
    }

    fun sample(nowNs: Long): String {
        val seconds = (nowNs - startNs) / 1e9
        if (seconds < .5) return "正在测量…\n等待首个采样周期"
        val mbps = (8 * bytes / seconds / 100000).roundToInt() / 10.0
        val echo = if (lastPing != 0L && nowNs - lastEchoNs <= 2_000_000_000L)
            ((lastEchoNs - lastPing) / 1_000_000).toString() else "–"
        fun fps(count: Int) = (count / seconds).roundToInt()
        fun avg(us: Long, count: Int = received) =
            if (count == 0) "–" else ((us / (100.0 * count)).roundToInt() / 10.0).toString()
        val report = "接收 ${fps(received)}   解码 ${fps(decoded)}   绘制 ${fps(drawn)} FPS${drawRange(nowNs)}" +
            "   ·   $mbps Mbps   ·   回显 $echo ms\n" +
            "平均耗时（ms）   采集 ${avg(capture)}   缩放 ${avg(resize)}   编码 ${avg(jpeg)}" +
            "   等待 ${avg(wait)}   解码 ${avg(decode, decoded)}"
        startNs = nowNs
        bytes = 0
        received = 0
        decoded = 0
        drawn = 0
        capture = 0
        resize = 0
        jpeg = 0
        wait = 0
        decode = 0
        return report
    }
}
