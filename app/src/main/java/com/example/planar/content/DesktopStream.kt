package com.example.planar.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import com.example.planar.content.DesktopLink.Event
import com.example.planar.content.DesktopLink.Packet
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.IOException
import java.util.concurrent.TimeUnit

// Session state is published on the main thread. Only the drawing layer reads the bitmap.
internal class DesktopStream(val link: DesktopLink) {
    var message by mutableStateOf("正在验证电脑…")
        private set
    var size by mutableStateOf(IntSize.Zero)
        private set
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var pointer by mutableStateOf<DesktopPoint?>(null)
        private set
    var allowed by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    var quality by mutableIntStateOf(2)
        private set
    val meter = DesktopMeter()
    private var updatedAt = 0L
    fun fresh() = updatedAt > 0L && android.os.SystemClock.elapsedRealtime() - updatedAt <= 1200

    fun stopGestures() {
        link.events.removeIf { it.op in 5..12 || it.op == 14 || it.op == 15 }
        release()
    }
    private var revision = 0

    fun release() = link.enqueue(Event(10))

    fun mouse(op: Int, p: DesktopPoint) {
        if (allowed && !paused) link.enqueue(Event(op, p.x, p.y))
    }

    fun togglePause() {
        release()
        paused = !paused
        revision++
        meter.reset()
        link.enqueue(Event(if (paused) 2 else 3))
    }

    fun changeQuality() {
        quality = (quality + 1) % 3
        meter.reset()
        link.enqueue(Event(4, quality.toFloat()))
    }

    suspend fun run() {
        withContext(Dispatchers.IO) { link.connect() }
        message = "核对码  ${link.number}   ·   请在电脑上核对并允许共享"
        withContext(Dispatchers.IO) { link.awaitApproval() }
        coroutineScope {
            val latest = Channel<Packet>(Channel.CONFLATED)
            launch(Dispatchers.IO) {
                try {
                    var next = 0L
                    while (isActive) {
                        if (System.nanoTime() >= next) {
                            link.write(Event(13))
                            next = System.nanoTime() + 500_000_000L
                        }
                        link.events.poll(100, TimeUnit.MILLISECONDS)?.let(link::write)
                    }
                } finally { runCatching { link.close() } }
            }
            launch(Dispatchers.IO) {
                while (isActive) {
                    val packet = link.receive()
                    meter.received(packet)
                    latest.trySend(packet)
                }
            }
            for (packet in latest) {
                // Heartbeats carry authorization even if the picture is frozen.
                allowed = packet.enabled
                if (paused || packet.bytes.isEmpty()) continue
                val before = revision
                val image = withContext(Dispatchers.Default) { decode(packet.bytes) }
                if (before != revision) continue
                pointer = if (packet.pointerX < 0) null else
                    DesktopPoint(packet.pointerX / 1_000_000f, packet.pointerY / 1_000_000f)
                size = IntSize(image.width, image.height)
                picture = image
                updatedAt = android.os.SystemClock.elapsedRealtime()
            }
        }
    }

    private fun decode(data: ByteArray): ImageBitmap {
        val start = System.nanoTime()
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, opts)
        if (opts.outWidth !in 1..1440 || opts.outHeight !in 1..4096) throw IOException("image")
        opts.inJustDecodeBounds = false
        opts.inPreferredConfig = Bitmap.Config.RGB_565
        val image = BitmapFactory.decodeByteArray(data, 0, data.size, opts) ?: throw IOException("image")
        meter.decoded(System.nanoTime() - start)
        return image.asImageBitmap()
    }
}

// Count distinct images submitted to DrawScope. A cursor redraw is not a new frame.
// No wall-clock synchronization with Windows is required for durations or ping echoes.
internal class DesktopMeter {
    private var stats = DesktopStats(System.nanoTime())
    private var previous: ImageBitmap? = null

    @Synchronized fun received(p: Packet) {
        stats.received(System.nanoTime(), p)
    }

    @Synchronized fun decoded(durationNs: Long) {
        stats.decoded(durationNs)
    }

    @Synchronized fun submitted(image: ImageBitmap) {
        if (image !== previous) {
            previous = image
            stats.submitted(System.nanoTime())
        }
    }

    @Synchronized fun reset() {
        // Preserve the last image identity so reopening the panel cannot count a redraw.
        stats = DesktopStats(System.nanoTime())
    }

    @Synchronized fun sample(): String = stats.sample(System.nanoTime())
}
