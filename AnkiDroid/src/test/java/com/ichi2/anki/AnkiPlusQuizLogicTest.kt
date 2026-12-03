// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnkiPlusQuizLogicTest {
    @Test
    fun `cleanField strips tags sound latex and extra space`() {
        val html = "<div>Hello&nbsp;<b>world</b></div>[sound:a.mp3]<br>  again [latex]x^2[/latex]"
        assertEquals("Hello world again", AnkiPlusLogic.cleanField(html))
    }

    @Test
    fun `clozes are found with hints`() {
        val text = "The {{c1::heart}} pumps {{c2::blood::fluid}}"
        val found = AnkiPlusLogic.clozes(text)
        assertEquals(listOf("heart", "blood"), found.map { it.answer })
        assertEquals("fluid", found[1].hint)
        assertTrue(AnkiPlusLogic.hasCloze(text))
        assertFalse(AnkiPlusLogic.hasCloze("no cloze here"))
    }

    @Test
    fun `cloze stem hides only the asked cloze`() {
        val text = "The {{c1::heart}} pumps {{c2::blood::fluid}}"
        assertEquals("The [...] pumps blood", AnkiPlusLogic.clozeStem(text, 1))
        assertEquals("The heart pumps [fluid]", AnkiPlusLogic.clozeStem(text, 2))
    }

    @Test
    fun `script detection separates Arabic from Latin`() {
        assertEquals(AnkiPlusLogic.Script.ARABIC, AnkiPlusLogic.scriptOf("القاهرة"))
        assertEquals(AnkiPlusLogic.Script.LATIN, AnkiPlusLogic.scriptOf("Cairo 123"))
        assertEquals(AnkiPlusLogic.Script.OTHER, AnkiPlusLogic.scriptOf("123"))
    }

    @Test
    fun `distractors are unique ignoring case and match the script`() {
        val out =
            AnkiPlusLogic.pickDistractors(
                "Paris",
                listOf("paris", "Rome", "ROME", "القاهرة", "Madrid", "Berlin", "Oslo"),
            )
        assertEquals(listOf("Rome", "Madrid", "Berlin"), out)
    }

    @Test
    fun `distractors can be fewer than asked for small decks`() {
        assertEquals(listOf("Rome"), AnkiPlusLogic.pickDistractors("Paris", listOf("Rome", "paris")))
        assertEquals(emptyList(), AnkiPlusLogic.pickDistractors("Paris", emptyList()))
    }

    @Test
    fun `pretty title formats underscores`() {
        assertEquals("My quiz file", AnkiPlusLogic.prettyTitle("my_quiz__file"))
        assertEquals("", AnkiPlusLogic.prettyTitle("  "))
    }

    @Test
    fun `accuracy and goal percent`() {
        assertEquals(0, AnkiPlusLogic.accuracyPercent(0, 0))
        assertEquals(66, AnkiPlusLogic.accuracyPercent(2, 3))
        assertEquals(100, AnkiPlusLogic.goalPercent(50, 20))
        assertEquals(50, AnkiPlusLogic.goalPercent(10, 20))
        assertEquals(0, AnkiPlusLogic.goalPercent(5, 0))
    }
}
