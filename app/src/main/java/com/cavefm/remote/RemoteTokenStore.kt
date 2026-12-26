package com.cavefm.remote

import com.cavefm.core.TimeProvider
import java.security.MessageDigest
import java.security.SecureRandom

/** Manages operator & guest pairing tokens, expiration, rate windows, and revocation. */
internal class RemoteTokenStore(
    private val clock: TimeProvider,
    private val maxRequestsPerMin: Int,
    private val onGuestRevoked: ((String) -> Unit)? = null,
) {
    private val lock = Any()
    private val tokens = mutableListOf<PairingToken>()
    private val rateWindows = mutableMapOf<String, ArrayDeque<Long>>()

    fun issue(
        ttlMs: Long,
        isGuest: Boolean,
    ): PairingToken =
        synchronized(lock) {
            tokens.removeAll { it.expiresAtMs <= clock.epochMillis() }
            if (tokens.size >= 16) tokens.removeAt(0)
            val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val tok = bytes.joinToString("") { "%02x".format(it) }
            val entry = PairingToken(tok, clock.epochMillis() + ttlMs, isGuest = isGuest)
            tokens += entry
            entry
        }

    fun match(candidate: String): PairingToken? =
        synchronized(lock) {
            if (candidate.isBlank()) return null
            val now = clock.epochMillis()
            tokens.removeAll { it.expiresAtMs <= now }
            tokens.firstOrNull { MessageDigest.isEqual(it.token.toByteArray(), candidate.toByteArray()) }
        }

    fun allowRate(token: String): Boolean =
        synchronized(lock) {
            val now = clock.epochMillis()
            rateWindows.keys.retainAll(tokens.map { it.token }.toSet())
            val rateWindow = rateWindows.getOrPut(token) { ArrayDeque() }
            while (rateWindow.isNotEmpty() && now - rateWindow.first() > 60_000L) rateWindow.removeFirst()
            if (rateWindow.size >= maxRequestsPerMin) return false
            rateWindow.addLast(now)
            true
        }

    fun revokeGuests() =
        synchronized(lock) {
            val guests = tokens.filter { it.isGuest }
            tokens.removeAll { it.isGuest }
            guests.forEach {
                rateWindows.remove(it.token)
                onGuestRevoked?.invoke(it.token)
            }
        }

    fun revokeAll() =
        synchronized(lock) {
            tokens.filter { it.isGuest }.forEach { onGuestRevoked?.invoke(it.token) }
            tokens.clear()
            rateWindows.clear()
        }
}
