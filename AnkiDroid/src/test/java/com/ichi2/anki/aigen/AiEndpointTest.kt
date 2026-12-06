// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.aigen

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiEndpointTest {
    @Test
    fun `local network hosts are recognised`() {
        listOf("localhost", "127.0.0.1", "192.168.1.20", "10.0.0.5", "172.16.3.4", "172.31.255.1", "mybox.local", "nas").forEach {
            assertTrue(AiEndpoint.isLocalHost(it), it)
        }
        listOf("8.8.8.8", "172.32.0.1", "api.openai.com", "example.com", "192.169.1.1").forEach {
            assertFalse(AiEndpoint.isLocalHost(it), it)
        }
    }

    @Test
    fun `cloud providers must use https`() {
        val r = AiEndpoint.check(AiProvider.OPENAI, "http://api.example.com/v1", "m")
        assertTrue(r is AiEndpoint.Check.Bad)
    }

    @Test
    fun `plain http is only allowed for local servers`() {
        assertTrue(AiEndpoint.check(AiProvider.LOCAL, "http://192.168.1.5:11434", "llama3") is AiEndpoint.Check.Ok)
        assertTrue(AiEndpoint.check(AiProvider.LOCAL, "http://example.com:11434", "llama3") is AiEndpoint.Check.Bad)
        assertTrue(AiEndpoint.check(AiProvider.LOCAL, "https://example.com", "llama3") is AiEndpoint.Check.Ok)
    }

    @Test
    fun `completions url is built from common bases`() {
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiEndpoint.completionsUrl("https://api.openai.com/v1/", AiProvider.OPENAI),
        )
        assertEquals("http://h:11434/v1/chat/completions", AiEndpoint.completionsUrl("http://h:11434", AiProvider.LOCAL))
        assertEquals("http://h:1234/v1/chat/completions", AiEndpoint.completionsUrl("http://h:1234/v1/chat/completions", AiProvider.LOCAL))
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            AiEndpoint.completionsUrl("https://api.groq.com/openai/v1", AiProvider.OPENAI),
        )
    }

    @Test
    fun `gemini url uses the fixed host and the model`() {
        val r = AiEndpoint.check(AiProvider.GEMINI, "ignored", "gemini-2.5-flash") as AiEndpoint.Check.Ok
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent", r.url)
    }
}
