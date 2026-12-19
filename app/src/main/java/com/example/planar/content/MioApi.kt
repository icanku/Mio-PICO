package com.example.planar.content

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

internal fun privateIp(ip: String): Boolean {
    val parts = ip.split('.')
    if (parts.size != 4 || parts.any { !it.matches(Regex("0|[1-9][0-9]{0,2}")) || it.toInt() > 255 }) return false
    val (a, b) = parts.map { it.toInt() }
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
}

internal class ApiFailure(val status: Int) : IOException()

internal fun parseState(text: String): MioState {
    val obj = JsonParser.parseString(text).asJsonObject
    val files = obj.getAsJsonArray("files").map { item ->
        val f = item.asJsonObject
        val values = f.getAsJsonArray("rows").mapIndexed { i, row ->
            require(row.asJsonObject["label"].asString == "周" + "一二三四五六日"[i])
            row.asJsonObject["value"].asString.toInt()
        }
        MioFile(f["id"].asString, f["name"].asString, f["unit"].asString, values)
    }
    val phase = Phase.valueOf(obj["phase"].asString.uppercase())
    val side = obj["side"].asString
    val name = obj["savedName"].asString
    require(side == "left" || side == "right")
    require((phase == Phase.SAVED) == name.isNotEmpty())
    return MioState(files, obj["selected"].asString, phase, side == "left", name,
        obj["revision"].asString.toLong().also { require(it >= 0) })
}

internal class Action(val revision: Long, val type: String, val value: String = "") {
    fun bytes() = JsonObject().apply {
        addProperty("revision", revision)
        addProperty("action", type)
        when (type) {
            "select" -> addProperty("id", value)
            "move" -> addProperty("side", value)
            "reset", "make", "save" -> Unit
            else -> error("Unknown action")
        }
    }.toString().toByteArray(Charsets.UTF_8)
}

internal class MioApi(ip: String, private val code: String) {
    init {
        require(privateIp(ip) && code.matches(Regex("[0-9]{6}")))
    }
    private val origin = "http://$ip:8787"

    fun request(action: Action? = null): MioState {
        val endpoint = if (action == null) "/api/state" else "/api/action"
        val conn = URL(origin + endpoint).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            conn.connectTimeout = 3000
            conn.readTimeout = 4000
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("X-Mio-Code", code)
            conn.setRequestProperty("Accept", "application/json")
            if (action != null) {
                val bytes = action.bytes()
                require(bytes.size in 1..2048)
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Origin", origin)
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val status = conn.responseCode
            if (status != 200) throw ApiFailure(status)
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return try { parseState(text) } catch (_: RuntimeException) { throw ApiFailure(0) }
        } finally {
            conn.disconnect()
        }
    }
}
