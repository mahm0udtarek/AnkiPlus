// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.aigen

import com.ichi2.anki.QuizImport
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GenParserTest {
    private val quizJson =
        """{"title":"Networking","questions":[
        {"stem":"Which are private ranges?","options":["10.0.0.1","8.8.8.8","192.168.1.1","1.1.1.1"],"correctIndices":[0,2],"explanation":"RFC 1918."},
        {"stem":"Bad index","options":["a","b"],"correctIndices":[5]},
        {"stem":"Only one option","options":["a"],"correctIndices":[0]}
        ]}"""

    @Test
    fun `quiz keeps valid questions and drops invalid ones`() {
        val p = GenParser.parseQuiz(quizJson)
        assertEquals("Networking", p.name)
        assertEquals(1, p.items.size)
        assertEquals(2, p.dropped)
        assertEquals(listOf(0, 2), p.items[0].correct)
    }

    @Test
    fun `code fences and chatter around the JSON are removed`() {
        val raw = "Sure! Here you go:\n```json\n$quizJson\n```\nHope it helps"
        assertEquals(1, GenParser.parseQuiz(raw).items.size)
    }

    @Test
    fun `html and scripts are stripped`() {
        val raw =
            """{"questions":[{"stem":"What is <b>TCP</b>?<script>alert(1)</script>","options":["<i>Protocol</i>","Fruit"],"correctIndices":[0]}]}"""
        val q = GenParser.parseQuiz(raw).items.single()
        assertEquals("What is TCP?", q.stem)
        assertEquals("Protocol", q.options[0])
    }

    @Test
    fun `letter prefixes on options are removed`() {
        val raw = """{"questions":[{"stem":"Pick","options":["A) one","B) two","C) three"],"correctIndices":[1]}]}"""
        assertEquals(
            listOf("one", "two", "three"),
            GenParser
                .parseQuiz(raw)
                .items
                .single()
                .options,
        )
    }

    @Test
    fun `broken json is reported`() {
        assertFailsWith<GenParseException> { GenParser.parseQuiz("not json at all") }
    }

    @Test
    fun `quiz text round trips through the existing quiz importer`() {
        val items = GenParser.parseQuiz(quizJson).items
        val parsed = QuizImport.parse(GenParser.toQuizText(items)) as QuizImport.Result.Ok
        assertEquals(listOf(0, 2), parsed.items.single().answers)
        assertEquals("RFC 1918.", parsed.items.single().explanation)
    }

    @Test
    fun `cloze cards need a deletion`() {
        val raw =
            """{"deckSuggestedName":"Net","cards":[
            {"front":"A {{c1::switch}} works at layer 2","back":"","tags":["layer 2","net"]},
            {"front":"No deletion here","back":"x"}]}"""
        val p = GenParser.parseCards(raw, cloze = true)
        assertEquals(1, p.items.size)
        assertEquals(1, p.dropped)
        assertEquals(listOf("layer_2", "net"), p.items[0].tags)
    }

    @Test
    fun `basic cards need front and back`() {
        val raw = """{"cards":[{"front":"Q","back":"A"},{"front":"Q2","back":""}]}"""
        val p = GenParser.parseCards(raw, cloze = false)
        assertEquals(1, p.items.size)
        assertTrue(p.dropped == 1)
    }
}
