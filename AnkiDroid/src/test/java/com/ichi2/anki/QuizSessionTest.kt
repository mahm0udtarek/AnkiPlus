// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuizSessionTest {
    private val state =
        QuizSessionState(
            questions =
                listOf(
                    QuizQuestion(
                        question = "Capital of France?",
                        answer = "Paris",
                        did = 42L,
                        parent = "Geography",
                        tags = setOf("europe"),
                        qw = setOf("capital", "france"),
                        choices = listOf("Berlin", "Paris", "Rome"),
                        correctIdx = listOf(1),
                        explanation = "Paris is the capital.",
                    ),
                ),
            index = 1,
            score = 1,
            picks = mapOf(0 to setOf(1)),
            shown = mapOf(0 to listOf("Berlin", "Paris", "Rome")),
            outcomes = mapOf(0 to true),
            flags = setOf(0),
            timedExam = true,
            examRemainingMs = 42_000L,
            quizLimit = 20,
            query = "deck:\"Geography\"",
            savedId = "q1723051234567",
        )

    @Test
    fun `a running session round trips through the saved state`() {
        val decoded = QuizSessionViewModel.decode(QuizSessionViewModel.encode(state))
        assertEquals(state, decoded)
        // The drawn option order survives, so a redraw cannot reshuffle the answers.
        assertEquals(listOf("Berlin", "Paris", "Rome"), decoded.shown[0])
        assertEquals(42_000L, decoded.examRemainingMs)
    }

    @Test
    fun `an empty session is recognised as empty`() {
        assertTrue(QuizSessionViewModel.decode(QuizSessionViewModel.encode(QuizSessionState())).isEmpty)
        assertFalse(QuizSessionViewModel.decode(QuizSessionViewModel.encode(state)).isEmpty)
    }
}
