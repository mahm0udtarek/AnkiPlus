// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import com.ichi2.anki.AnkiPlusLogic.Streak
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnkiPlusLogicTest {
    @Test
    fun `parseDigits reads Arabic-Indic and ASCII digits`() {
        assertEquals(123, AnkiPlusLogic.parseDigits("١٢٣"))
        assertEquals(45, AnkiPlusLogic.parseDigits("4 5"))
        assertNull(AnkiPlusLogic.parseDigits("abc"))
        assertNull(AnkiPlusLogic.parseDigits("99999999999999999999"))
    }

    @Test
    fun `parseStudiedCount takes the first number`() {
        assertEquals(12, AnkiPlusLogic.parseStudiedCount("Studied 12 cards in 3 minutes today"))
        assertEquals(7, AnkiPlusLogic.parseStudiedCount("درست ٧ بطاقات اليوم"))
        assertEquals(0, AnkiPlusLogic.parseStudiedCount("No cards studied today"))
        assertEquals(0, AnkiPlusLogic.parseStudiedCount(""))
    }

    @Test
    fun `studyDay rolls over at 4 AM local time`() {
        val hour = 3_600_000L
        val day = 86_400_000L
        // 03:59 UTC on day 10 still belongs to day 9 with a UTC timezone
        assertEquals(9, AnkiPlusLogic.studyDay(10 * day + 3 * hour + 59 * 60_000L, 0))
        // 04:00 is the next day
        assertEquals(10, AnkiPlusLogic.studyDay(10 * day + 4 * hour, 0))
        // UTC+2: 01:30 local (23:30 UTC) is still the previous study day
        assertEquals(10, AnkiPlusLogic.studyDay(11 * day - 30 * 60_000L, 2 * hour))
    }

    @Test
    fun `studyDay handles times before 1970`() {
        assertEquals(-1, AnkiPlusLogic.studyDay(-1, 0))
    }

    @Test
    fun `streak starts at one on first study`() {
        assertEquals(Streak(1, 100), AnkiPlusLogic.updateStreak(Streak(0, -1), 100, 5))
    }

    @Test
    fun `streak increments on consecutive days and is idempotent within a day`() {
        val s1 = AnkiPlusLogic.updateStreak(Streak(3, 99), 100, 1)
        assertEquals(Streak(4, 100), s1)
        assertEquals(s1, AnkiPlusLogic.updateStreak(s1, 100, 50))
    }

    @Test
    fun `streak resets after a missed day`() {
        assertEquals(Streak(1, 105), AnkiPlusLogic.updateStreak(Streak(9, 103), 105, 2))
    }

    @Test
    fun `streak does not change without studying`() {
        val s = Streak(4, 99)
        assertEquals(s, AnkiPlusLogic.updateStreak(s, 100, 0))
    }

    @Test
    fun `streakToShow keeps yesterday's streak alive and hides stale ones`() {
        assertEquals(4, AnkiPlusLogic.streakToShow(Streak(4, 100), 100))
        assertEquals(4, AnkiPlusLogic.streakToShow(Streak(4, 99), 100))
        assertEquals(0, AnkiPlusLogic.streakToShow(Streak(4, 98), 100))
    }

    @Test
    fun `words supports Arabic and drops punctuation and single letters`() {
        assertEquals(setOf("capital", "france"), AnkiPlusLogic.words("The Capital, of France?").minus("the").minus("of"))
        assertEquals(setOf("عاصمة", "مصر"), AnkiPlusLogic.words("ما عاصمة مصر؟").minus("ما"))
        assertTrue(AnkiPlusLogic.words("a b c").isEmpty())
    }

    @Test
    fun `escapeQuery escapes search metacharacters`() {
        assertEquals("a\\\"b", AnkiPlusLogic.escapeQuery("a\"b"))
        assertEquals("a\\*b\\_c", AnkiPlusLogic.escapeQuery("a*b_c"))
        assertEquals("a\\\\b", AnkiPlusLogic.escapeQuery("a\\b"))
        assertEquals("عربي::فرعي", AnkiPlusLogic.escapeQuery("عربي::فرعي"))
    }

    @Test
    fun `distractorScore prefers shared words, shared tags and similar length`() {
        val q = setOf("capital", "france")
        val tags = setOf("geo")
        val close = AnkiPlusLogic.distractorScore(q, tags, 5, setOf("capital", "spain"), tags, 6, 0)
        val far = AnkiPlusLogic.distractorScore(q, tags, 5, setOf("river"), emptySet(), 50, 0)
        assertTrue(close > far)
    }

    @Test
    fun `quickAddValid requires a non-blank front only`() {
        assertTrue(AnkiPlusLogic.quickAddValid("capital of France"))
        assertTrue(AnkiPlusLogic.quickAddValid("  عربي  "))
        assertTrue(!AnkiPlusLogic.quickAddValid(""))
        assertTrue(!AnkiPlusLogic.quickAddValid("   \n\t"))
    }
}
