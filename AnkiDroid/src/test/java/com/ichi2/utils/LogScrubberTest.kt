// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.utils

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LogScrubberTest {
    private val dataDir = "/app/private/com.mahmoudtarek.cardplus"

    @Test
    fun `private directories are replaced`() {
        val text = "$dataDir/files/collection.anki2 and $dataDir/databases/collection.anki2"
        val scrubbed = LogScrubber.scrub(text, listOf(dataDir), emptyList())
        assertEquals(
            "<app-private>/files/collection.anki2 and <app-private>/databases/collection.anki2",
            scrubbed,
        )
    }

    @Test
    fun `the longest private path wins`() {
        val text = "$dataDir/files/collection.anki2"
        val scrubbed = LogScrubber.scrub(text, listOf(dataDir, "$dataDir/files"), emptyList())
        assertEquals("<app-private>/collection.anki2", scrubbed)
    }

    @Test
    fun `no private path survives`() {
        val text = "Error at $dataDir/files/foo.kt:12"
        val scrubbed = LogScrubber.scrub(text, listOf(dataDir), emptyList())
        assertFalse(scrubbed.contains(dataDir))
    }

    @Test
    fun `timezone identifiers are replaced`() {
        val scrubbed = LogScrubber.scrub("Time zone: Africa/Cairo", emptyList(), listOf("Africa/Cairo"))
        assertEquals("Time zone: <timezone>", scrubbed)
    }

    @Test
    fun `text which only looks like a timezone is kept`() {
        val scrubbed = LogScrubber.scrub("GMT+2 and Africa/Cairo", emptyList(), listOf("Africa/Cairo"))
        assertEquals("GMT+2 and <timezone>", scrubbed)
    }

    @Test
    fun `plain text is untouched`() {
        val text = "AnkiDroid Version = 2.20.0"
        assertEquals(text, LogScrubber.scrub(text, emptyList(), emptyList()))
    }
}
