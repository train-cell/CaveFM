package com.cavefm.ui

fun progressFraction(
    progressMs: Long,
    durationMs: Long,
): Float = if (durationMs <= 0L) 0f else (progressMs.toFloat() / durationMs).coerceIn(0f, 1f)

fun formatClock(millis: Long): String {
    val seconds = millis.coerceAtLeast(0L) / 1000L
    return "%02d:%02d".format(seconds / 60L, seconds % 60L)
}

fun maskCredential(value: String): String =
    when {
        value.isBlank() -> "Not set"
        value.length <= 4 -> "••••"
        else -> "••••••••${value.takeLast(4)}"
    }

fun percentLabel(fraction: Float): String = "${(fraction.coerceIn(0f, 1f) * 100).toInt()}%"
