// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.aigen

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GenPlanTest {
    private fun words(n: Int) = List(n) { "w" }.joinToString(" ")

    @Test
    fun `pages are batched to about five thousand words`() {
        val pages = (1..12).map { PageText(it, words(1000)) }
        val chunks = GenPlan.chunk(pages)
        assertEquals(3, chunks.size)
        assertEquals(listOf(1, 2, 3, 4, 5), chunks[0].pages)
        assertTrue(chunks.all { GenPlan.wordCount(it.text) <= GenPlan.MAX_WORDS + 50 })
    }

    @Test
    fun `pages without text become image batches`() {
        val pages = (1..6).map { PageText(it, "") } + PageText(7, words(100))
        val chunks = GenPlan.chunk(pages)
        assertEquals(3, chunks.size)
        assertEquals(listOf(1, 2, 3, 4), chunks[0].imagePages)
        assertEquals(listOf(7), chunks[2].pages)
    }

    @Test
    fun `counts per batch add up to the total`() {
        listOf(10 to 3, 20 to 7, 5 to 9).forEach { (total, k) ->
            assertEquals(total, (0 until k).sumOf { GenPlan.countFor(total, it, k) })
        }
    }
}
