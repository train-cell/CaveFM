package com.cavefm.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.net.Socket

/** HTTP/1.1 helper routines for [CouchRemoteServer] keeping networking codec separate from routing. */
internal object RemoteHttpCodec {
    fun encodeStatus(
        st: RemoteStatusSnapshot,
        isGuest: Boolean,
    ): String =
        Json.encodeToString(
            buildJsonObject {
                put("trackTitle", st.trackTitle)
                put("trackArtist", st.trackArtist)
                put("activeDj", st.activeDj)
                put("albumArtUrl", st.albumArtUrl ?: "")
                put("mode", st.mode)
                put("guest", isGuest)
                put("guestEnabled", st.guestEnabled)
                put("djs", JsonArray(st.djs.map { JsonPrimitive(it) }))
            },
        )

    fun writeResult(
        s: Socket,
        res: RemoteCommandResult,
    ) {
        val json =
            Json.encodeToString(
                buildJsonObject {
                    put("ok", res.ok)
                    put("status", res.status)
                    res.reason?.let { put("reason", it) }
                    res.shoutoutId?.let { put("id", it) }
                    res.requestId?.let { put("requestId", it) }
                },
            )
        writeResponse(s, res.httpStatus(), "application/json; charset=utf-8", json)
    }

    fun readHeaders(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var prev = 0
        var count = 0
        while (count < 8192) {
            val b = input.read()
            if (b < 0) return null
            sb.append(b.toChar())
            count++
            if (b == '\n'.code && prev == '\r'.code && sb.endsWith("\r\n\r\n")) return sb.toString().removeSuffix("\r\n\r\n")
            prev = b
        }
        return null
    }

    fun writeResponse(
        socket: Socket,
        status: String,
        contentType: String,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header =
            "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nX-Frame-Options: DENY\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().write(header.toByteArray(Charsets.US_ASCII))
        socket.getOutputStream().write(bytes)
        socket.getOutputStream().flush()
    }
}
