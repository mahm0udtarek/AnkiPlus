// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Decides which URLs the AI generator may talk to and builds the final request URL.
// Cloud providers must use https. Local LLMs may use plain http only on a local network address
// (loopback, private ranges, link-local, ".local" or a bare hostname), and the user confirms it once per host.
package com.ichi2.anki.aigen

import java.net.URI

object AiEndpoint {
    sealed class Check {
        data class Ok(
            val url: String,
            val host: String,
            val cleartext: Boolean,
        ) : Check()

        data class Bad(
            val message: String,
        ) : Check()
    }

    fun check(
        provider: AiProvider,
        baseUrl: String,
        model: String,
    ): Check {
        if (provider == AiProvider.GEMINI) {
            if (model.isBlank() || model.any { it.isWhitespace() || it == '/' || it == '?' }) {
                return Check.Bad("Enter a valid Gemini model name, for example gemini-2.5-flash.")
            }
            val url = "https://${AiSettings.GEMINI_HOST}/v1beta/models/$model:generateContent"
            return Check.Ok(url, AiSettings.GEMINI_HOST, false)
        }
        val raw = baseUrl.trim()
        if (raw.isEmpty()) return Check.Bad("Enter the server URL.")
        val uri =
            try {
                URI(raw)
            } catch (e: Exception) {
                return Check.Bad("That URL is not valid.")
            }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (host.isNullOrEmpty() || (scheme != "http" && scheme != "https")) {
            return Check.Bad("The URL must start with https:// (or http:// for a server on your own network).")
        }
        if (uri.userInfo != null) return Check.Bad("Do not put a username or password in the URL.")
        val cleartext = scheme == "http"
        if (cleartext && (provider == AiProvider.OPENAI || !isLocalHost(host))) {
            return Check.Bad(
                if (provider == AiProvider.OPENAI) {
                    "Cloud providers must use https:// so your key is encrypted in transit."
                } else {
                    "Plain http:// is only allowed for servers on your own network. Use https:// for $host."
                },
            )
        }
        if (model.isBlank()) return Check.Bad("Enter a model name.")
        return Check.Ok(completionsUrl(raw, provider), host, cleartext)
    }

    /** Turns "https://api.openai.com/v1" or "http://host:11434" into the chat completions URL. */
    fun completionsUrl(
        base: String,
        provider: AiProvider,
    ): String {
        val trimmed = base.trim().trimEnd('/')
        if (trimmed.endsWith("/chat/completions")) return trimmed
        val path = URI(trimmed).path.orEmpty()
        return when {
            trimmed.endsWith("/v1") -> "$trimmed/chat/completions"
            provider == AiProvider.LOCAL && path.isEmpty() -> "$trimmed/v1/chat/completions"
            else -> "$trimmed/chat/completions"
        }
    }

    /** A host on the user's own network. No DNS lookup is done. */
    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase().removePrefix("[").removeSuffix("]")
        if (h == "localhost" || h == "::1" || h.endsWith(".local") || h.endsWith(".lan")) return true
        val parts = h.split('.')
        if (parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254)
        }
        if (h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")) return h.contains(':')
        return !h.contains('.') && !h.contains(':')
    }
}
