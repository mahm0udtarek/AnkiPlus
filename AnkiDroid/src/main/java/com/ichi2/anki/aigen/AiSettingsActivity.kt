// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// More -> AI Study Generator Settings: choose a provider, enter URL / model / key, test the connection.
package com.ichi2.anki.aigen

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.ichi2.anki.common.utils.android.showThemedToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class AiSettingsActivity : AppCompatActivity() {
    private val settings by lazy { AiSettings(this) }
    private var provider = AiProvider.GEMINI
    private var testJob: Job? = null

    private lateinit var note: TextView
    private lateinit var urlLabel: TextView
    private lateinit var urlField: EditText
    private lateinit var modelField: EditText
    private lateinit var keyLabel: TextView
    private lateinit var keyField: EditText
    private lateinit var removeKey: MaterialButton
    private lateinit var result: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        provider = settings.provider
        val col =
            AiUi.column(this).apply {
                setPadding(
                    AiUi.dp(this@AiSettingsActivity, 20),
                    AiUi.dp(this@AiSettingsActivity, 16),
                    AiUi.dp(this@AiSettingsActivity, 20),
                    AiUi.dp(this@AiSettingsActivity, 32),
                )
            }
        col.addView(AiUi.label(this, "AI Study Generator", 22f, AiUi.TEXT, true))
        col.addView(
            AiUi.label(this, "Bring your own key or use a model on your own network. Nothing is sent anywhere until you generate.").apply {
                setPadding(0, AiUi.dp(this@AiSettingsActivity, 4), 0, AiUi.dp(this@AiSettingsActivity, 8))
            },
        )
        col.addView(AiUi.heading(this, "PROVIDER"))
        col.addView(AiUi.radios(this, AiProvider.entries.map { it.label }, provider.ordinal) { switchTo(AiProvider.entries[it]) })
        note = AiUi.label(this, "").apply { setPadding(0, AiUi.dp(this@AiSettingsActivity, 8), 0, AiUi.dp(this@AiSettingsActivity, 4)) }
        col.addView(note)
        urlLabel = AiUi.heading(this, "SERVER URL")
        urlField = AiUi.field(this, "https://api.openai.com/v1", uri = true)
        modelField = AiUi.field(this, "Model")
        keyLabel = AiUi.heading(this, "API KEY")
        keyField = AiUi.field(this, "API key", password = true)
        removeKey =
            AiUi.button(this, "Remove saved key", false) {
                settings.clearKey(provider)
                showToast("Key removed")
                load()
            }
        col.addView(urlLabel)
        col.addView(urlField)
        col.addView(AiUi.heading(this, "MODEL"))
        col.addView(modelField)
        col.addView(keyLabel)
        col.addView(keyField)
        col.addView(removeKey)
        result =
            AiUi
                .label(
                    this,
                    "",
                    14f,
                    AiUi.MUTED,
                ).apply { setPadding(0, AiUi.dp(this@AiSettingsActivity, 8), 0, AiUi.dp(this@AiSettingsActivity, 8)) }
        col.addView(AiUi.button(this, "Test connection", false) { test() })
        col.addView(result)
        col.addView(AiUi.button(this, "Save", true) { save() })
        col.addView(
            AiUi.label(
                this,
                "Your API key is encrypted on this device with the Android Keystore. It is not included in backups and is never written to logs.",
                12f,
            ),
        )
        val scroll = AiUi.scroll(this, col)
        scroll.setBackgroundColor(AiUi.BG)
        AiUi.insets(scroll)
        setContentView(scroll)
        title = "AI Study Generator Settings"
        load()
    }

    private fun showToast(text: String) = showThemedToast(this, text, true)

    private fun switchTo(p: AiProvider) {
        provider = p
        result.text = ""
        load()
    }

    /** Fills the fields from the saved values of the selected provider. */
    private fun load() {
        val p = provider
        urlField.setText(settings.baseUrl(p))
        urlField.hint = if (p == AiProvider.LOCAL) "http://192.168.1.x:11434/v1/chat/completions" else "https://api.openai.com/v1"
        modelField.setText(settings.model(p))
        keyField.setText("")
        val hasKey = settings.hasKey(p)
        keyField.hint = if (hasKey) "Saved (encrypted). Type to replace." else "API key"
        val showUrl = p != AiProvider.GEMINI
        urlLabel.visibility = if (showUrl) View.VISIBLE else View.GONE
        urlField.visibility = if (showUrl) View.VISIBLE else View.GONE
        val needsKey = p != AiProvider.LOCAL
        keyLabel.visibility = if (needsKey) View.VISIBLE else View.GONE
        keyField.visibility = if (needsKey) View.VISIBLE else View.GONE
        removeKey.visibility = if (needsKey && hasKey) View.VISIBLE else View.GONE
        note.text =
            when (p) {
                AiProvider.GEMINI ->
                    "Uses generativelanguage.googleapis.com. Default model: gemini-2.5-flash. " +
                        "Get a key from Google AI Studio."
                AiProvider.OPENAI ->
                    "Works with OpenAI, Groq, OpenRouter, DeepSeek and similar. Enter the base URL " +
                        "(ending in /v1), the model ID and your key. https is required."
                AiProvider.LOCAL ->
                    "Ollama or LM Studio on your network, for example http://192.168.1.20:11434. " +
                        "No key needed. Plain http is only allowed for local network addresses, " +
                        "and you confirm each one."
            }
    }

    private fun currentConfig(): AiConfig =
        AiConfig(
            provider,
            urlField.text.toString().trim(),
            modelField.text.toString().trim(),
            keyField.text.toString().trim().ifEmpty {
                settings.config(provider).apiKey
            },
        )

    /** Validates the fields. Asks once per host before allowing plain http on the local network. */
    private fun validated(then: (AiConfig) -> Unit) {
        val cfg = currentConfig()
        when (val check = AiEndpoint.check(cfg.provider, cfg.baseUrl, cfg.model)) {
            is AiEndpoint.Check.Bad -> {
                result.setTextColor(AiUi.ERROR)
                result.text = check.message
            }
            is AiEndpoint.Check.Ok -> {
                if (check.cleartext && !settings.isHostConfirmed(check.host)) {
                    AlertDialog
                        .Builder(this)
                        .setTitle("Unencrypted local connection")
                        .setMessage(
                            "Requests to ${check.host} will use plain http. Anyone on that network could read them. Only continue if this is your own computer or server.",
                        ).setPositiveButton("Allow ${check.host}") { _, _ ->
                            settings.confirmHost(check.host)
                            then(cfg)
                        }.setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    then(cfg)
                }
            }
        }
    }

    private fun save() =
        validated { cfg ->
            val typed = keyField.text.toString().trim()
            settings.save(cfg.provider, cfg.baseUrl, cfg.model, typed.ifEmpty { null })
            showToast("Saved")
            load()
        }

    private fun test() =
        validated { cfg ->
            testJob?.cancel()
            result.setTextColor(AiUi.MUTED)
            result.text = "Testing\u2026"
            testJob =
                lifecycleScope.launch {
                    try {
                        val msg = AiClient(cfg).test()
                        result.setTextColor(AiUi.OK)
                        result.text = "\u2713 $msg"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AiException) {
                        result.setTextColor(AiUi.ERROR)
                        result.text = e.message
                    } catch (e: Exception) {
                        result.setTextColor(AiUi.ERROR)
                        result.text = "Unexpected problem. Check the URL and model, then try again."
                    }
                }
        }
}
