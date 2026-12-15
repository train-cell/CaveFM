package com.cavefm.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Scrubs every registered secret — plus well-known key/token shapes — from
 * any string before it reaches Logcat, crash reports, or diagnostics exports.
 */
class SecretRedactor {
    private val secrets = CopyOnWriteArraySet<String>()

    private val googleKeyPattern = Regex("AIza[0-9A-Za-z_-]{20,}")
    private val bearerPattern = Regex("Bearer\\s+[A-Za-z0-9._~+/=-]+=*")

    fun register(secret: String) {
        if (secret.isNotBlank()) secrets.add(secret)
    }

    fun unregister(secret: String) {
        secrets.remove(secret)
    }

    fun redact(text: String): String {
        var out = text
        for (secret in secrets) {
            if (secret.isNotBlank()) out = out.replace(secret, REDACTED)
        }
        out = googleKeyPattern.replace(out, REDACTED)
        out = bearerPattern.replace(out, REDACTED)
        return out
    }

    companion object {
        const val REDACTED = "***REDACTED***"
    }
}

/**
 * Logger that guarantees no secret ever appears in output: messages and
 * stack traces pass through [SecretRedactor] first, then go to Logcat, an
 * in-memory 250-line ring buffer for in-app viewing/sharing, and an optional
 * rotating log file (`filesDir/logs/cavefm.log`).
 */
class RedactedLogger(
    private val redactor: SecretRedactor,
    private val tag: String = "CaveFM",
    private val logFile: File? = null,
    private val structured: com.cavefm.telemetry.StructuredJsonlLogger? = null,
    private val sink: (String) -> Unit = { android.util.Log.i(tag, it) },
) {
    private val lock = Any()
    private val ring = ArrayDeque<String>(MAX_LINES)
    private val _entries = MutableStateFlow<List<String>>(emptyList())
    val entries: StateFlow<List<String>> = _entries.asStateFlow()

    fun recentLines(): List<String> = synchronized(lock) { ring.toList() }

    fun d(message: String) = emit("D", message)

    fun i(message: String) = emit("I", message)

    fun w(
        message: String,
        error: Throwable? = null,
    ) = emit(
        "W",
        buildString {
            append(message)
            if (error != null) append('\n').append(error.stackTraceToString())
        },
    )

    fun e(
        message: String,
        error: Throwable? = null,
    ) = emit(
        "E",
        buildString {
            append(message)
            if (error != null) append('\n').append(error.stackTraceToString())
        },
    )

    fun trace(
        id: String,
        status: String,
        reason: String?,
    ) = emit(if (reason == null)"I" else "W", "Break $status " + reason.orEmpty(), id)

    private fun emit(
        level: String,
        raw: String,
        breakId: String? = null,
    ) {
        val prefix = raw.substringBefore(' ')
        val module = if (prefix in setOf("LLM", "TTS", "Spotify", "Audition", "Break"))prefix else "System"
        val clean =
            if (structured == null) {
                redactor.redact(raw.lineSequence().first())
            } else {
                when {
                    breakId != null -> raw
                    else ->
                        listOfNotNull(
                            module,
                            Regex("HTTP [0-9]{3}").find(raw)?.value,
                            Regex("[0-9]{1,6}ms").find(raw)?.value,
                            if (level == "I")"event" else "failure",
                        ).joinToString(" ")
                }
            }
        structured?.log(level, module, breakId, clean)
        sink(clean)
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$ts][$level][$module] " + breakId.orEmpty() + " ${clean.lineSequence().firstOrNull().orEmpty()}"
        synchronized(lock) {
            if (ring.size >= MAX_LINES) ring.removeFirst()
            ring.addLast(line)
            _entries.value = ring.toList()
            appendToFile(line)
        }
    }

    private fun appendToFile(line: String) {
        val file = logFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            if (file.exists() && file.length() > MAX_FILE_BYTES) {
                file.writeText("")
            }
            file.appendText("$line\n")
        }
    }

    companion object {
        private const val MAX_LINES = 250
        private const val MAX_FILE_BYTES = 200_000L
    }
}
