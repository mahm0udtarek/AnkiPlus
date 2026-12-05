// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// AI study generator: provider settings. Non secret values live in a small preferences file.
// API keys are encrypted with an Android Keystore AES/GCM key and stored in noBackupFilesDir,
// so they are never part of a backup and are never logged.
package com.ichi2.anki.aigen

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class AiProvider(
    val id: String,
    val label: String,
) {
    GEMINI("gemini", "Google Gemini"),
    OPENAI("openai", "OpenAI-compatible cloud"),
    LOCAL("local", "Local LLM (Ollama / LM Studio)"),
    ;

    companion object {
        fun fromId(id: String?): AiProvider = entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

data class AiConfig(
    val provider: AiProvider,
    val baseUrl: String,
    val model: String,
    val apiKey: String,
) {
    /** Never prints the key. */
    override fun toString(): String = "AiConfig(provider=${provider.id}, baseUrl=$baseUrl, model=$model)"
}

/** AES/GCM encryption with a non exportable Android Keystore key. */
class SecretStore(
    private val dir: File,
) {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec
                .Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun file(name: String) = File(dir, "ai_secret_$name.bin")

    fun put(
        name: String,
        value: String,
    ) {
        if (value.isEmpty()) {
            remove(name)
            return
        }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val body = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        dir.mkdirs()
        file(name).writeBytes(byteArrayOf(iv.size.toByte()) + iv + body)
    }

    /** Null when nothing is stored or the key can no longer decrypt it. */
    fun get(name: String): String? {
        val f = file(name)
        if (!f.isFile) return null
        return try {
            val bytes = f.readBytes()
            val ivLen = bytes[0].toInt() and 0xFF
            val iv = bytes.copyOfRange(1, 1 + ivLen)
            val body = bytes.copyOfRange(1 + ivLen, bytes.size)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(body), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    fun has(name: String): Boolean = file(name).isFile

    fun remove(name: String) {
        file(name).delete()
    }

    private companion object {
        const val ALIAS = "ankiplus_ai_key_v1"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}

/** Reads and writes the AI settings. Cheap to create: nothing happens until a method is called. */
class AiSettings(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val prefs by lazy { appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val secrets by lazy { SecretStore(appContext.noBackupFilesDir) }

    var provider: AiProvider
        get() = AiProvider.fromId(prefs.getString("provider", null))
        set(v) = prefs.edit().putString("provider", v.id).apply()

    fun baseUrl(p: AiProvider): String = prefs.getString("base_${p.id}", null) ?: defaultBase(p)

    fun model(p: AiProvider): String = prefs.getString("model_${p.id}", null) ?: defaultModel(p)

    fun hasKey(p: AiProvider): Boolean = secrets.has(p.id)

    fun save(
        p: AiProvider,
        baseUrl: String,
        model: String,
        newKey: String?,
    ) {
        prefs
            .edit()
            .putString("provider", p.id)
            .putString("base_${p.id}", baseUrl.trim())
            .putString("model_${p.id}", model.trim())
            .apply()
        if (newKey != null && newKey.isNotBlank()) secrets.put(p.id, newKey.trim())
    }

    fun clearKey(p: AiProvider) = secrets.remove(p.id)

    /** The config for [p], using [overrideKey] when given (e.g. a key typed but not saved yet). */
    fun config(
        p: AiProvider = provider,
        overrideKey: String? = null,
    ): AiConfig = AiConfig(p, baseUrl(p), model(p), overrideKey?.takeIf { it.isNotBlank() } ?: (secrets.get(p.id) ?: ""))

    /** True when the provider has what it needs to make a request. */
    fun isReady(p: AiProvider = provider): Boolean {
        val c = config(p)
        return when (p) {
            AiProvider.GEMINI -> c.apiKey.isNotEmpty() && c.model.isNotEmpty()
            AiProvider.OPENAI -> c.apiKey.isNotEmpty() && c.baseUrl.isNotEmpty() && c.model.isNotEmpty()
            AiProvider.LOCAL -> c.baseUrl.isNotEmpty() && c.model.isNotEmpty()
        }
    }

    fun isHostConfirmed(host: String): Boolean = host in (prefs.getStringSet("cleartext_hosts", emptySet()) ?: emptySet())

    fun confirmHost(host: String) {
        val set = HashSet(prefs.getStringSet("cleartext_hosts", emptySet()) ?: emptySet())
        set.add(host)
        prefs.edit().putStringSet("cleartext_hosts", set).apply()
    }

    companion object {
        private const val PREFS = "ankiplus_ai"
        const val GEMINI_HOST = "generativelanguage.googleapis.com"

        fun defaultBase(p: AiProvider): String =
            when (p) {
                AiProvider.GEMINI -> "https://$GEMINI_HOST"
                AiProvider.OPENAI -> "https://api.openai.com/v1"
                AiProvider.LOCAL -> ""
            }

        fun defaultModel(p: AiProvider): String =
            when (p) {
                AiProvider.GEMINI -> "gemini-2.5-flash"
                AiProvider.OPENAI -> "gpt-4o-mini"
                AiProvider.LOCAL -> "llama3.1"
            }
    }
}
