package dev.gunsweat.remoteagent.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
private data class StoredRecent(
    val baseUrl: String,
    val label: String,
    val tokenEnc: String,
    val lastUsed: Long,
)

/**
 * Small credential vault backed by an Android Keystore AES-GCM key. Only server addresses and
 * labels are stored in plain preferences; tokens never leave the app sandbox unencrypted.
 */
class SecureStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("remoteagent", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun loadRecents(): List<RecentConnection> {
        val raw = prefs.getString(KEY_RECENTS, null) ?: return emptyList()
        val stored = runCatching { json.decodeFromString<List<StoredRecent>>(raw) }.getOrDefault(emptyList())
        return stored.mapNotNull { item ->
            val token = decrypt(item.tokenEnc) ?: return@mapNotNull null
            RecentConnection(item.baseUrl, item.label, token, item.lastUsed)
        }.sortedByDescending { it.lastUsed }
    }

    fun saveRecent(baseUrl: String, label: String, token: String) {
        val encrypted = encrypt(token) ?: return
        val updated = loadRecents().filterNot { it.baseUrl == baseUrl }.toMutableList()
        updated.add(0, RecentConnection(baseUrl, label, token, System.currentTimeMillis()))
        writeRecents(updated.take(MAX_RECENTS))
    }

    fun touchRecent(baseUrl: String) {
        val recents = loadRecents().toMutableList()
        val index = recents.indexOfFirst { it.baseUrl == baseUrl }
        if (index >= 0) {
            val item = recents.removeAt(index).copy(lastUsed = System.currentTimeMillis())
            recents.add(0, item)
            writeRecents(recents.take(MAX_RECENTS))
        }
    }

    fun removeRecent(baseUrl: String) {
        val recents = loadRecents().filterNot { it.baseUrl == baseUrl }
        writeRecents(recents)
    }

    private fun writeRecents(recents: List<RecentConnection>) {
        val stored = recents.mapNotNull { item ->
            val encrypted = encrypt(item.token) ?: return@mapNotNull null
            StoredRecent(item.baseUrl, item.label, encrypted, item.lastUsed)
        }
        prefs.edit().putString(KEY_RECENTS, json.encodeToString(stored)).apply()
    }

    fun themeMode(): ThemeMode = runCatching {
        ThemeMode.valueOf(prefs.getString(KEY_THEME, ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name)
    }.getOrDefault(ThemeMode.SYSTEM)

    fun saveThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun alertsEnabled(): Boolean = prefs.getBoolean(KEY_ALERTS, false)

    fun setAlertsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALERTS, enabled).apply()
    }

    /** The computer the alerts come from, or null after disconnecting. */
    fun alertsTarget(): String? = prefs.getString(KEY_ALERTS_TARGET, null)

    fun setAlertsTarget(baseUrl: String?) {
        prefs.edit().putString(KEY_ALERTS_TARGET, baseUrl).apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, packed, 0, iv.size)
        System.arraycopy(encrypted, 0, packed, iv.size, encrypted.size)
        Base64.encodeToString(packed, Base64.NO_WRAP)
    }.getOrNull()

    private fun decrypt(encoded: String): String? = runCatching {
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        if (packed.size <= IV_BYTES) return@runCatching null
        val iv = packed.copyOfRange(0, IV_BYTES)
        val encrypted = packed.copyOfRange(IV_BYTES, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "remoteagent_token_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val KEY_RECENTS = "recents_v1"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_ALERTS = "alerts"
        private const val KEY_ALERTS_TARGET = "alerts_target"
        private const val MAX_RECENTS = 8
    }
}
