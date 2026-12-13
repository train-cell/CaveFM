package com.cavefm.core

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
 * stack traces pass through [SecretRedactor] first.
 */
class RedactedLogger(
    private val redactor: SecretRedactor,
    private val tag: String = "CaveFM",
    private val sink: (String) -> Unit = { android.util.Log.d(tag, it) },
) {
    fun d(message: String) = sink(redactor.redact(message))

    fun i(message: String) = sink(redactor.redact(message))

    fun w(
        message: String,
        error: Throwable? = null,
    ) = sink(
        redactor.redact(
            buildString {
                append(message)
                if (error != null) append('\n').append(redactor.redact(error.stackTraceToString()))
            },
        ),
    )

    fun e(
        message: String,
        error: Throwable? = null,
    ) = sink(
        redactor.redact(
            buildString {
                append(message)
                if (error != null) append('\n').append(redactor.redact(error.stackTraceToString()))
            },
        ),
    )
}
