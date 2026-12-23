package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class CredentialRecord(
    val apiKey: String,
    val accountId: String = "",
    val updatedAtMs: Long = 0L,
)

interface CredentialStore {
    fun get(providerId: ProviderId): CredentialRecord?
    fun save(providerId: ProviderId, record: CredentialRecord)
    fun remove(providerId: ProviderId)
    fun clearAll()
    fun listConfiguredProviders(): Set<ProviderId>
}

data class KeyValidationResult(
    val valid: Boolean,
    val error: String? = null,
    val warning: String? = null,
)

object CredentialValidator {
    fun maskKey(raw: String): String {
        val k = raw.trim()
        if (k.isEmpty()) return ""
        return when {
            k.length <= 8 -> "••••"
            k.length <= 14 -> "${k.take(2)}••••${k.takeLast(2)}"
            else -> "${k.take(4)}••••${k.takeLast(4)}"
        }
    }

    fun validateFormat(
        providerId: ProviderId,
        rawApiKey: String,
        rawAccountId: String = "",
    ): KeyValidationResult {
        val key = rawApiKey.trim()
        if (key.isEmpty()) {
            return KeyValidationResult(false, "API key cannot be empty.")
        }
        if (key.any { it.isWhitespace() || it.code < 0x20 }) {
            return KeyValidationResult(false, "API key must not contain spaces or control characters.")
        }
        if (key.length < 16) {
            return KeyValidationResult(false, "API key looks too short (${key.length} chars).")
        }
        if (providerId.requiresAccountId) {
            val acct = rawAccountId.trim()
            if (acct.isEmpty()) {
                return KeyValidationResult(false, "${providerId.displayName} requires your Account ID.")
            }
            if (!Regex("^[a-fA-F0-9]{16,64}$").matches(acct)) {
                return KeyValidationResult(
                    valid = false,
                    error = "Cloudflare Account ID should be a 32-character hex string.",
                )
            }
        }
        val warning = when (providerId) {
            ProviderId.GROQ -> if (!key.startsWith("gsk_")) "Groq API keys usually start with 'gsk_'." else null
            ProviderId.NVIDIA -> if (!key.startsWith("nvapi-")) "NVIDIA NIM keys usually start with 'nvapi-'." else null
            ProviderId.GEMINI -> if (!key.startsWith("AIza") && !key.startsWith("AQ.")) {
                "Google AI Studio keys usually start with 'AIza' or 'AQ.' — Test Connection to confirm."
            } else {
                null
            }
            ProviderId.CLOUDFLARE -> null
        }
        return KeyValidationResult(valid = true, warning = warning)
    }
}

/** Pure in-memory store used in unit tests. */
class InMemoryCredentialStore : CredentialStore {
    private val map = LinkedHashMap<ProviderId, CredentialRecord>()

    override fun get(providerId: ProviderId): CredentialRecord? = map[providerId]

    override fun save(providerId: ProviderId, record: CredentialRecord) {
        map[providerId] = record.copy(apiKey = record.apiKey.trim(), accountId = record.accountId.trim())
    }

    override fun remove(providerId: ProviderId) {
        map.remove(providerId)
    }

    override fun clearAll() {
        map.clear()
    }

    override fun listConfiguredProviders(): Set<ProviderId> = map.keys.toSet()
}

/**
 * Pure symmetric cipher helper abstracted from AndroidKeyStore so encryption envelope logic
 * (IV generation, concatenation, tamper rejection) can be tested directly on JVM.
 */
object AesGcmEnvelope {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LEN = 12
    private const val TAG_BITS = 128

    fun encrypt(key: SecretKey, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv.size == IV_LEN) { "Unexpected GCM IV size: ${iv.size}" }
        val ct = cipher.doFinal(plaintext)
        return ByteArray(iv.size + ct.size).also { out ->
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(ct, 0, out, iv.size, ct.size)
        }
    }

    fun decrypt(key: SecretKey, envelope: ByteArray): ByteArray {
        require(envelope.size > IV_LEN) { "Encrypted credential payload is truncated." }
        val iv = envelope.copyOfRange(0, IV_LEN)
        val ct = envelope.copyOfRange(IV_LEN, envelope.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ct)
    }
}

/**
 * Android Keystore-backed AES-256-GCM credential storage.
 *
 * Keys are encrypted with a hardware-backed (where available) Keystore master key before being
 * saved into private `SharedPreferences`. API keys are never written in plaintext, never placed
 * in BuildConfig/resources, and never logged.
 */
class KeystoreCredentialStore(context: Context) : CredentialStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    override fun get(providerId: ProviderId): CredentialRecord? {
        val encoded = prefs.getString(keyFor(providerId), null) ?: return null
        return runCatching {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            val plain = AesGcmEnvelope.decrypt(getOrCreateSecretKey(), raw).decodeToString()
            val obj = JsonCodec.parseObject(plain)
            val apiKey = obj.str("apiKey")?.trim().orEmpty()
            if (apiKey.isEmpty()) return null
            CredentialRecord(
                apiKey = apiKey,
                accountId = obj.str("accountId")?.trim().orEmpty(),
                updatedAtMs = obj.long("updatedAtMs") ?: 0L,
            )
        }.getOrNull()
    }

    @Synchronized
    override fun save(providerId: ProviderId, record: CredentialRecord) {
        val json = JsonCodec.stringify(
            JsonCodec.objOf(
                "apiKey" to JsonCodec.str(record.apiKey.trim()),
                "accountId" to JsonCodec.str(record.accountId.trim()),
                "updatedAtMs" to JsonCodec.num(record.updatedAtMs),
            ),
        )
        val encrypted = AesGcmEnvelope.encrypt(getOrCreateSecretKey(), json.encodeToByteArray())
        val encoded = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        prefs.edit().putString(keyFor(providerId), encoded).apply()
    }

    @Synchronized
    override fun remove(providerId: ProviderId) {
        prefs.edit().remove(keyFor(providerId)).apply()
    }

    @Synchronized
    override fun clearAll() {
        prefs.edit().clear().apply()
    }

    @Synchronized
    override fun listConfiguredProviders(): Set<ProviderId> =
        ProviderId.entries.filter { prefs.contains(keyFor(it)) && get(it) != null }.toSet()

    private fun keyFor(providerId: ProviderId): String = "cred_${providerId.id}"

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private companion object {
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "capcraft_pro_ai_byok_v1"
        const val PREFS_NAME = "capcraft-ai-credentials"
    }
}
