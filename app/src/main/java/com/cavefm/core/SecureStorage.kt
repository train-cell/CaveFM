package com.cavefm.core

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Symmetric encryption abstraction. Production uses the Android Keystore
 * (hardware-backed AES-256-GCM); JVM tests use [AesGcmSecretCipher] with a
 * software key so the exact same round-trip contract is verified off-device.
 */
interface SecretCipher {
    /** Returns `iv (12 bytes) || ciphertext+tag`. */
    fun encrypt(plaintext: ByteArray): ByteArray

    fun decrypt(blob: ByteArray): ByteArray

    companion object {
        const val IV_LENGTH_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}

/** Pure-JCE AES-256-GCM cipher used by unit tests and as the fallback path. */
class AesGcmSecretCipher(
    private val key: SecretKey,
) : SecretCipher {
    constructor(rawKey: ByteArray) : this(SecretKeySpec(rawKey, "AES"))

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val iv = ByteArray(SecretCipher.IV_LENGTH_BYTES)
        SecureRandom().nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(SecretCipher.GCM_TAG_BITS, iv))
        return iv + cipher.doFinal(plaintext)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > SecretCipher.IV_LENGTH_BYTES) { "Blob too short for GCM IV" }
        val iv = blob.copyOfRange(0, SecretCipher.IV_LENGTH_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(SecretCipher.GCM_TAG_BITS, iv))
        return cipher.doFinal(blob, SecretCipher.IV_LENGTH_BYTES, blob.size - SecretCipher.IV_LENGTH_BYTES)
    }
}

/**
 * Android Keystore backed AES-256-GCM cipher. The master key never leaves
 * the hardware-backed keystore; blobs are `iv || ciphertext+tag`.
 */
class AndroidKeystoreSecretCipher(
    private val alias: String = ALIAS_MASTER_KEY,
) : SecretCipher {
    private fun masterKey(): SecretKey {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keystore.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec =
            KeyGenParameterSpec
                .Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        return KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }
            .generateKey()
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // Android Keystore forbids caller-provided IVs when randomized encryption is enabled (default).
        cipher.init(Cipher.ENCRYPT_MODE, masterKey())
        val iv = cipher.iv
        require(iv != null && iv.size == SecretCipher.IV_LENGTH_BYTES) {
            "Unexpected AndroidKeyStore GCM IV size: ${iv?.size}"
        }
        return iv + cipher.doFinal(plaintext)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > SecretCipher.IV_LENGTH_BYTES) { "Blob too short for GCM IV" }
        val iv = blob.copyOfRange(0, SecretCipher.IV_LENGTH_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(SecretCipher.GCM_TAG_BITS, iv))
        return cipher.doFinal(blob, SecretCipher.IV_LENGTH_BYTES, blob.size - SecretCipher.IV_LENGTH_BYTES)
    }

    companion object {
        const val ALIAS_MASTER_KEY = "cavefm_master_key"
    }
}

/** Minimal key/value persistence abstraction (SharedPreferences in production). */
interface KeyValueStore {
    fun getString(key: String): String?

    fun putString(
        key: String,
        value: String,
    )

    fun remove(key: String)
}

class SharedPreferencesStore(
    private val prefs: SharedPreferences,
) : KeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(
        key: String,
        value: String,
    ) = prefs.edit { putString(key, value) }

    override fun remove(key: String) = prefs.edit { remove(key) }
}

/**
 * Encrypted-at-rest store for every secret CaveFM owns: BYOK Gemini keys and
 * the Spotify OAuth2 PKCE token set. Values are AES-256-GCM encrypted via
 * [SecretCipher], Base64-encoded, and kept in private storage only.
 */
class SecureStorage(
    private val cipher: SecretCipher,
    private val store: KeyValueStore,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun geminiApiKeys(): List<String> {
        val raw = store.getString(KEY_GEMINI_KEYS) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<String>>(
                cipher.decrypt(Base64.getDecoder().decode(raw)).decodeToString(),
            )
        }.getOrDefault(emptyList())
    }

    fun setGeminiApiKeys(keys: List<String>) {
        val blob = cipher.encrypt(json.encodeToString(keys).encodeToByteArray())
        store.putString(KEY_GEMINI_KEYS, Base64.getEncoder().encodeToString(blob))
    }

    fun addGeminiApiKey(key: String) {
        val current = geminiApiKeys().toMutableList()
        if (key.isNotBlank() && key !in current) current.add(key.trim())
        setGeminiApiKeys(current)
    }

    fun removeGeminiApiKey(key: String) {
        setGeminiApiKeys(geminiApiKeys().filterNot { it == key })
    }

    var spotifyClientId: String
        get() = store.getString(KEY_SPOTIFY_CLIENT_ID)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_SPOTIFY_CLIENT_ID, value)

    var spotifyAccessToken: String
        get() = store.getString(KEY_SPOTIFY_ACCESS_TOKEN)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_SPOTIFY_ACCESS_TOKEN, value)

    var spotifyRefreshToken: String
        get() = store.getString(KEY_SPOTIFY_REFRESH_TOKEN)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_SPOTIFY_REFRESH_TOKEN, value)

    var spotifyTokenExpiresAtEpochSec: Long
        get() = store.getString(KEY_SPOTIFY_EXPIRES_AT)?.let { decryptToString(it).toLongOrNull() } ?: 0L
        set(value) = putOrRemove(KEY_SPOTIFY_EXPIRES_AT, value.toString())

    var spotifyPendingVerifier: String
        get() = store.getString(KEY_SPOTIFY_PKCE_VERIFIER)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_SPOTIFY_PKCE_VERIFIER, value)

    var spotifyPendingState: String
        get() = store.getString(KEY_SPOTIFY_PKCE_STATE)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_SPOTIFY_PKCE_STATE, value)

    var localLanApiToken: String
        get() = store.getString(KEY_LOCAL_LAN_TOKEN)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_LOCAL_LAN_TOKEN, value)

    var lanMetricsToken: String
        get() = store.getString(KEY_LAN_METRICS_TOKEN)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_LAN_METRICS_TOKEN, value)

    var webhookUrl: String
        get() = store.getString(KEY_WEBHOOK_URL)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_WEBHOOK_URL, value)

    var webhookBearerToken: String
        get() = store.getString(KEY_WEBHOOK_TOKEN)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_WEBHOOK_TOKEN, value)

    var automationToken: String
        get() = store.getString(KEY_AUTOMATION_TOKEN)?.let { decryptToString(it) } ?: ""
        set(value) = putOrRemove(KEY_AUTOMATION_TOKEN, value)

    /** Every live secret, used to register them with the [SecretRedactor]. */
    fun allSecrets(): List<String> =
        buildList {
            addAll(geminiApiKeys())
            listOf(
                spotifyClientId,
                spotifyAccessToken,
                spotifyRefreshToken,
                localLanApiToken,
                lanMetricsToken,
                webhookBearerToken,
                automationToken,
            ).filter { it.isNotBlank() }.forEach { add(it) }
        }

    private fun putOrRemove(
        key: String,
        value: String,
    ) {
        if (value.isBlank()) {
            store.remove(key)
        } else {
            val blob = cipher.encrypt(value.toByteArray(Charsets.UTF_8))
            store.putString(key, Base64.getEncoder().encodeToString(blob))
        }
    }

    private fun decryptToString(encoded: String): String =
        runCatching { String(cipher.decrypt(Base64.getDecoder().decode(encoded)), Charsets.UTF_8) }
            .getOrDefault("")

    companion object {
        const val KEY_GEMINI_KEYS = "gemini_api_keys"
        const val KEY_SPOTIFY_CLIENT_ID = "spotify_client_id"
        const val KEY_SPOTIFY_ACCESS_TOKEN = "spotify_access_token"
        const val KEY_SPOTIFY_REFRESH_TOKEN = "spotify_refresh_token"
        const val KEY_SPOTIFY_EXPIRES_AT = "spotify_token_expires_at"
        const val KEY_SPOTIFY_PKCE_VERIFIER = "spotify_pkce_verifier"
        const val KEY_SPOTIFY_PKCE_STATE = "spotify_pkce_state"
        const val KEY_LOCAL_LAN_TOKEN = "local_lan_api_token"
        const val KEY_LAN_METRICS_TOKEN = "lan_metrics_bearer_token"
        const val KEY_WEBHOOK_URL = "outbound_webhook_url"
        const val KEY_WEBHOOK_TOKEN = "outbound_webhook_token"
        const val KEY_AUTOMATION_TOKEN = "local_automation_token"

        fun fromContext(context: Context): SecureStorage =
            SecureStorage(
                cipher = AndroidKeystoreSecretCipher(),
                store =
                    SharedPreferencesStore(
                        context.applicationContext.getSharedPreferences("cavefm_secrets", Context.MODE_PRIVATE),
                    ),
            )
    }
}
