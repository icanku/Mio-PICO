package com.example.planar.content

import java.io.*
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.*

// Pin the ephemeral PC certificate to the digits entered from the local helper.
// No session is accepted by the PC until the user also checks this connection's number.
internal class DesktopLink(private val ip: String, pin: String) : Closeable {
    val number = SecureRandom().nextInt(900000) + 100000
    private val socket: SSLSocket
    private lateinit var input: DataInputStream
    private lateinit var output: DataOutputStream

    init {
        require(privateIp(ip) && pin.matches(Regex("[0-9]{12}")))
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) {
                throw CertificateException()
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {
                val cert = chain.firstOrNull() ?: throw CertificateException()
                cert.checkValidity()
                val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                val digits = BigInteger(1, digest).mod(BigInteger.TEN.pow(12))
                if (String.format(Locale.ROOT, "%012d", digits) != pin) throw CertificateException()
            }
        }
        val context = SSLContext.getInstance("TLSv1.3")
        context.init(null, arrayOf(trust), null)
        socket = context.socketFactory.createSocket() as SSLSocket
    }

    fun connect() {
        socket.enabledProtocols = arrayOf("TLSv1.3")
        socket.connect(InetSocketAddress(ip, 8788), 4500)
        socket.soTimeout = 5500
        socket.tcpNoDelay = true
        socket.startHandshake()
        input = DataInputStream(socket.inputStream)
        output = DataOutputStream(socket.outputStream)
        output.writeInt(number)
        output.flush()
    }

    fun awaitApproval() {
        socket.soTimeout = 50000
        if (input.readUnsignedByte() != 5) throw IOException("version")
        socket.soTimeout = 6000
    }

    data class Packet(
        val bytes: ByteArray, val enabled: Boolean, val ping: Long,
        val captureUs: Int, val resizeUs: Int, val jpegUs: Int, val waitUs: Int,
        val pointerX: Int, val pointerY: Int
    )
    data class Event(val op: Int, val x: Float = 0f, val y: Float = 0f)
    val events = java.util.concurrent.ArrayBlockingQueue<Event>(64)
    // Do not take write()'s socket lock on the UI thread, even under backpressure.
    fun enqueue(event: Event): Unit = synchronized(events) {
        if (events.offer(event)) return@synchronized
        // On overload discard pending gestures, release any drag, then converge
        // to the most recent pause and quality settings, including this event.
        val pending = ArrayList<Event>(65)
        events.drainTo(pending)
        pending.add(event)
        events.offer(Event(10))
        pending.lastOrNull { it.op == 2 || it.op == 3 }?.let(events::offer)
        pending.lastOrNull { it.op == 4 }?.let(events::offer)
        Unit
    }
    @Synchronized fun write(event: Event) {
        val buf = ByteArrayOutputStream()
        DataOutputStream(buf).apply {
            writeByte(event.op)
            when(event.op) {
                4 -> writeByte(event.x.toInt())
                13 -> writeLong(System.nanoTime())
                14, 15 -> Unit // fixed previous/next browser tab, no key payload
                in 5..12 -> { writeFloat(event.x); writeFloat(event.y) }
            }
        }
        output.write(buf.toByteArray())
        output.flush()
    }
    fun receive(): Packet {
        val length = input.readInt()
        if (length !in 0..4_194_304) throw IOException()
        val enabled = input.readBoolean()
        val ping = input.readLong()
        // V0.5 uses the same header for a frame and for a paused heartbeat.
        val captureUs = input.readInt()
        val resizeUs = input.readInt()
        val jpegUs = input.readInt()
        val waitUs = input.readInt()
        val pointerX = input.readInt()
        val pointerY = input.readInt()
        if (minOf(captureUs, resizeUs, jpegUs, waitUs) < 0 ||
            !(pointerX == -1 && pointerY == -1 ||
              pointerX in 0..1_000_000 && pointerY in 0..1_000_000)) throw IOException("header")
        val bytes = ByteArray(length)
        input.readFully(bytes)
        write(Event(1))
        return Packet(bytes, enabled, ping, captureUs, resizeUs, jpegUs, waitUs, pointerX, pointerY)
    }

    override fun close() = socket.close()
}
