// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// The running quiz session, kept outside the activity so a rotation, a split-screen resize or a
// process death cannot reshuffle the options or lose the user's place.
package com.ichi2.anki

import androidx.annotation.VisibleForTesting
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One question of a running quiz, in the form the quiz screen needs it. */
@Serializable
data class QuizQuestion(
    val question: String,
    val answer: String,
    val did: Long = 0L,
    val parent: String = "",
    val tags: Set<String> = emptySet(),
    val qw: Set<String> = emptySet(),
    val choices: List<String> = emptyList(),
    val correctIdx: List<Int> = emptyList(),
    val explanation: String = "",
)

/**
 * Everything needed to put the quiz screen back exactly where the user left it.
 *
 * [shown] holds the option list that was drawn for each question. Distractors are generated from
 * the deck and shuffled, so without this a redraw would present the same question with its
 * options in a different order.
 */
@Serializable
data class QuizSessionState(
    val questions: List<QuizQuestion> = emptyList(),
    val index: Int = 0,
    val score: Int = 0,
    val picks: Map<Int, Set<Int>> = emptyMap(),
    val shown: Map<Int, List<String>> = emptyMap(),
    val outcomes: Map<Int, Boolean> = emptyMap(),
    val flags: Set<Int> = emptySet(),
    val retrying: Boolean = false,
    val timedExam: Boolean = false,
    val examRemainingMs: Long = 0L,
    val quizLimit: Int = 10,
    val query: String = "",
    val savedId: String? = null,
) {
    val isEmpty: Boolean get() = questions.isEmpty()
}

/**
 * Holds [QuizSessionState] across activity recreation, and writes it into the
 * [SavedStateHandle] so the session also survives the process being killed in the background.
 *
 * The timer's remaining time lives here too: the activity cancels the countdown when it pauses
 * and restarts it from [QuizSessionState.examRemainingMs] when it resumes, so time spent in
 * another app never counts against the exam.
 */
class QuizSessionViewModel(
    private val handle: SavedStateHandle,
) : ViewModel() {
    var state: QuizSessionState = read(handle)

    /** True when a session was restored rather than started fresh. */
    val restored: Boolean get() = !state.isEmpty

    /** Writes the current state to the saved state handle. */
    fun save() {
        handle[KEY] = json.encodeToString(QuizSessionState.serializer(), state)
    }

    companion object {
        private const val KEY = "quizSession"

        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        /** Reads the stored session, falling back to an empty one when it is absent or unreadable. */
        @VisibleForTesting
        fun read(handle: SavedStateHandle): QuizSessionState {
            val raw = handle.get<String>(KEY) ?: return QuizSessionState()
            return try {
                json.decodeFromString(QuizSessionState.serializer(), raw)
            } catch (e: Exception) {
                QuizSessionState()
            }
        }

        /** Encodes a state, used by [save] and by tests. */
        @VisibleForTesting
        fun encode(state: QuizSessionState): String = json.encodeToString(QuizSessionState.serializer(), state)

        /** Decodes a state written by [encode]. */
        @VisibleForTesting
        fun decode(raw: String): QuizSessionState = json.decodeFromString(QuizSessionState.serializer(), raw)
    }
}
