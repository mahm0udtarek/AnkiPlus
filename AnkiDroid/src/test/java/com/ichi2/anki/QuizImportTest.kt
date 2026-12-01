// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuizImportTest {
    private fun ok(text: String): List<QuizImport.Item> = (QuizImport.parse(text) as QuizImport.Result.Ok).items

    @Test
    fun `parses questions with letter, number and text answers`() {
        val items =
            ok(
                """
                Q: Capital of France?
                A: Berlin
                B) Paris
                C. Rome
                Answer: B

                question: 2 + 2
                A: 3
                B: 4
                Answer: 2

                Q: Largest planet
                A: Mars
                B: Jupiter
                answer = jupiter
                """.trimIndent(),
            )
        assertEquals(3, items.size)
        assertEquals("Capital of France?", items[0].question)
        assertEquals(listOf("Berlin", "Paris", "Rome"), items[0].choices)
        assertEquals(1, items[0].answerIndex)
        assertEquals(1, items[1].answerIndex)
        assertEquals(1, items[2].answerIndex)
    }

    @Test
    fun `supports Arabic text, comments and a BOM`() {
        val items = ok("\uFEFF# my quiz\nQ: عاصمة مصر؟\nA: القاهرة\nB: الجيزة\nAnswer: A")
        assertEquals("عاصمة مصر؟", items[0].question)
        assertEquals(0, items[0].answerIndex)
    }

    @Test
    fun `reports a missing answer with the line number`() {
        val r = QuizImport.parse("Q: one\nA: x\nB: y")
        assertTrue(r is QuizImport.Result.Error && "line 1" in r.message && "Answer" in r.message)
    }

    @Test
    fun `rejects an answer that is not a choice, too few choices and junk`() {
        assertTrue(QuizImport.parse("Q: q\nA: x\nB: y\nAnswer: D") is QuizImport.Result.Error)
        assertTrue(QuizImport.parse("Q: q\nA: x\nAnswer: A") is QuizImport.Result.Error)
        assertTrue(QuizImport.parse("hello") is QuizImport.Result.Error)
        assertTrue(QuizImport.parse("") is QuizImport.Result.Error)
    }
}
