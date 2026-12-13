package com.cavefm.core

import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.testutil.TestFixtures
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Skeptical security suite: AES-GCM round-trip, IV uniqueness, encrypted-at-rest
 * storage, secret redaction (messages + stack traces), and zero-secret exports.
 */
class RedactedLoggerAndSecurityTest {

    private fun softwareCipher(): SecretCipher {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return AesGcmSecretCipher(key)
    }

    @Test
    fun aesGcmRoundTripsArbitraryBytes() {
        val cipher = softwareCipher()
        val plaintext = "Cave FM secret 🔑 108.8".toByteArray(Charsets.UTF_8)
        val blob = cipher.encrypt(plaintext)
        assertArrayEquals(plaintext, cipher.decrypt(blob))
    }

    @Test
    fun aesGcmProducesUniqueIvPerEncryption() {
        val cipher = softwareCipher()
        val plaintext = "same-plaintext".toByteArray()
        val a = cipher.encrypt(plaintext)
        val b = cipher.encrypt(plaintext)
        assertNotEquals("Identical ciphertexts imply a reused IV", a.toList(), b.toList())
        assertArrayEquals(plaintext, cipher.decrypt(a))
        assertArrayEquals(plaintext, cipher.decrypt(b))
    }

    @Test
    fun aesGcmTamperedBlobFailsAuthentication() {
        val cipher = softwareCipher()
        val blob = cipher.encrypt("payload".toByteArray())
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 0xFF).toByte()
        runCatching { cipher.decrypt(blob) }.let {
            assertTrue("GCM must reject a tampered blob", it.isFailure)
        }
    }

    @Test
    fun secureStorageEncryptsGeminiKeysAtRest() {
        val store = FakeKeyValueStore()
        val storage = SecureStorage(softwareCipher(), store)
        storage.addGeminiApiKey(TestFixtures.geminiKey)
        storage.addGeminiApiKey("AIzaSySecond-0987654321zyxwvuts")

        val raw = store.map[SecureStorage.KEY_GEMINI_KEYS]!!
        assertFalse("Plaintext key leaked into storage", raw.contains(TestFixtures.geminiKey))
        assertEquals(listOf(TestFixtures.geminiKey, "AIzaSySecond-0987654321zyxwvuts"), storage.geminiApiKeys())

        storage.removeGeminiApiKey(TestFixtures.geminiKey)
        assertEquals(listOf("AIzaSySecond-0987654321zyxwvuts"), storage.geminiApiKeys())
    }

    @Test
    fun secureStorageRoundTripsSpotifyTokens() {
        val store = FakeKeyValueStore()
        val storage = SecureStorage(softwareCipher(), store)
        storage.spotifyClientId = "cavefm-client-id"
        storage.spotifyAccessToken = TestFixtures.spotifyToken
        storage.spotifyRefreshToken = TestFixtures.spotifyRefresh
        storage.spotifyTokenExpiresAtEpochSec = 1_900_000_000L

        assertEquals("cavefm-client-id", storage.spotifyClientId)
        assertEquals(TestFixtures.spotifyToken, storage.spotifyAccessToken)
        assertEquals(TestFixtures.spotifyRefresh, storage.spotifyRefreshToken)
        assertEquals(1_900_000_000L, storage.spotifyTokenExpiresAtEpochSec)

        val allRaw = store.map.values.joinToString("|")
        assertFalse(allRaw.contains(TestFixtures.spotifyToken))
        assertFalse(allRaw.contains(TestFixtures.spotifyRefresh))
    }

    @Test
    fun redactorScrubsRegisteredSecretsAndKnownShapes() {
        val redactor = SecretRedactor()
        redactor.register(TestFixtures.geminiKey)
        redactor.register(TestFixtures.spotifyToken)

        val message = "Calling Gemini with ${TestFixtures.geminiKey} and token ${TestFixtures.spotifyToken}"
        val redacted = redactor.redact(message)
        assertFalse(redacted.contains(TestFixtures.geminiKey))
        assertFalse(redacted.contains(TestFixtures.spotifyToken))
        assertTrue(redacted.contains(SecretRedactor.REDACTED))
    }

    @Test
    fun redactorScrubsUnregisteredAizaKeysAndBearerTokens() {
        val redactor = SecretRedactor()
        val stray = "AIzaSyUnregisteredKey-1234567890abcd"
        val redacted = redactor.redact("url=$stray header=Bearer eyJhbGciOiJIUzI1NiJ9.abc==")
        assertFalse(redacted.contains(stray))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertEquals(2, Regex(Regex.escape(SecretRedactor.REDACTED)).findAll(redacted).count())
    }

    @Test
    fun redactedLoggerScrubsStackTraces() {
        val redactor = SecretRedactor()
        redactor.register(TestFixtures.geminiKey)
        val lines = mutableListOf<String>()
        val logger = RedactedLogger(redactor, sink = { lines.add(it) })

        val boom = RuntimeException("failed for ${TestFixtures.geminiKey}")
        logger.e("generation failed", boom)

        assertEquals(1, lines.size)
        val out = lines.single()
        assertFalse("Stack trace leaked the key", out.contains(TestFixtures.geminiKey))
        assertTrue(out.contains("generation failed"))
    }

    @Test
    fun settingsExportContainsZeroSecrets() {
        val store = FakeKeyValueStore()
        val repo = com.cavefm.data.repo.SettingsRepository(store)
        val exported = repo.exportJson()
        assertFalse(exported.contains("AIza"))
        assertFalse(exported.contains("token"))
        assertFalse(exported.contains(TestFixtures.spotifyToken))
    }

    @Test
    fun secureStorageAllSecretsFeedsRedactor() {
        val store = FakeKeyValueStore()
        val storage = SecureStorage(softwareCipher(), store)
        storage.addGeminiApiKey(TestFixtures.geminiKey)
        storage.spotifyAccessToken = TestFixtures.spotifyToken

        val redactor = SecretRedactor()
        storage.allSecrets().forEach { redactor.register(it) }
        val redacted = redactor.redact("key=${TestFixtures.geminiKey} token=${TestFixtures.spotifyToken}")
        assertFalse(redacted.contains(TestFixtures.geminiKey))
        assertFalse(redacted.contains(TestFixtures.spotifyToken))
    }

    @Test
    fun blobLayoutIsIvPlusCiphertextPlusTag() {
        val cipher = softwareCipher()
        val plaintext = ByteArray(64) { it.toByte() }
        val blob = cipher.encrypt(plaintext)
        // GCM: 12-byte IV + 64-byte ciphertext + 16-byte tag.
        assertEquals(12 + 64 + 16, blob.size)
        assertArrayEquals(plaintext, cipher.decrypt(blob))
    }
}