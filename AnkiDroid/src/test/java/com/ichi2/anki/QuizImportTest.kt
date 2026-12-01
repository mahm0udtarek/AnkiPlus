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

    @Test
    fun `parses several correct answers`() {
        val items =
            ok(
                """
                Q: Primary colours?
                A: Red
                B: Green
                C: Blue
                D: Pink
                Answer: A,C

                Q: Next
                A: x
                B: y
                C: z
                Answer: c, a

                Q: Numbers
                A: x
                B: y
                C: z
                Answer: 1;3

                Q: Words
                A: Paris
                B: Rome
                C: Oslo
                Answer: Oslo, paris

                Q: Spaces
                A: x
                B: y
                C: z
                Answer: A B
                """.trimIndent(),
            )
        assertEquals(listOf(0, 2), items[0].answers)
        assertEquals(listOf(0, 2), items[1].answers)
        assertEquals(listOf(0, 2), items[2].answers)
        assertEquals(listOf(0, 2), items[3].answers)
        assertEquals(listOf(0, 1), items[4].answers)
    }

    @Test
    fun `supports the Arabic comma and keeps a single answer single`() {
        val items = ok("Q: س\nA: ا\nB: ب\nC: ج\nAnswer: A\u060CB\n\nQ: t\nA: x\nB: y\nAnswer: B")
        assertEquals(listOf(0, 1), items[0].answers)
        assertEquals(listOf(1), items[1].answers)
        assertEquals(1, items[1].answerIndex)
    }

    @Test
    fun `an answer text containing a comma is still one answer`() {
        val items = ok("Q: q\nA: Paris, France\nB: Rome\nAnswer: Paris, France")
        assertEquals(listOf(0), items[0].answers)
    }

    @Test
    fun `rejects a multi answer with an unknown part`() {
        assertTrue(QuizImport.parse("Q: q\nA: x\nB: y\nC: z\nAnswer: A,Z") is QuizImport.Result.Error)
        assertTrue(QuizImport.parse("Q: q\nA: x\nB: y\nAnswer: A,D") is QuizImport.Result.Error)
    }
}
