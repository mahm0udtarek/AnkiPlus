// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.

package com.ichi2.anki

/**
 * Pure helpers for the AnkiPlus home-screen stats and quiz mode.
 * Kept free of Android and collection access so they can be unit tested.
 */
internal object AnkiPlusLogic {
    private const val DAY_MS = 86_400_000L

    /** Daily goal progress as a percentage from 0 to 100. */
    fun goalPercent(
        studied: Int,
        goal: Int,
    ): Int = if (goal <= 0) 0 else (minOf(studied.toLong(), goal.toLong()) * 100 / goal).toInt()

    /** A quick-add note needs a non-blank front; the back may be empty. */
    fun quickAddValid(front: String): Boolean = front.isNotBlank()

    /** Anki's default "next day starts at" hour. */
    private const val ROLLOVER_HOURS = 4L

    /**
     * Converts a string made of decimal digits in any script (e.g. Arabic-Indic) to an Int.
     * Non-digit characters are ignored. Returns null if there are no digits or the value overflows.
     */
    fun parseDigits(text: String): Int? =
        text
            .map { Character.digit(it, 10) }
            .filter { it >= 0 }
            .joinToString("")
            .toIntOrNull()

    /** The first run of decimal digits in the "studied today" summary, or 0 when none. */
    fun parseStudiedCount(text: String): Int = Regex("\\p{Nd}+").find(text)?.value?.let { parseDigits(it) } ?: 0

    /** Day number used for streaks: local time shifted by Anki's default 4 AM rollover. */
    fun studyDay(
        nowMs: Long,
        timeZoneOffsetMs: Long,
    ): Long = Math.floorDiv(nowMs + timeZoneOffsetMs - ROLLOVER_HOURS * 3_600_000L, DAY_MS)

    data class Streak(
        val days: Int,
        val lastDay: Long,
    )

    /** Streak after seeing [studiedToday] cards studied on [today]. */
    fun updateStreak(
        current: Streak,
        today: Long,
        studiedToday: Int,
    ): Streak {
        if (studiedToday <= 0 || current.lastDay == today) return current
        val days = if (current.lastDay == today - 1) current.days + 1 else 1
        return Streak(days, today)
    }

    /** Streak length to display: it is still alive if the last study day is today or yesterday. */
    fun streakToShow(
        streak: Streak,
        today: Long,
    ): Int = if (streak.lastDay == today || streak.lastDay == today - 1) streak.days else 0

    /** Lowercased words made of letters or digits in any script, longer than one character. */
    fun words(text: String): Set<String> =
        text
            .lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 }
            .toSet()

    /** Escapes a deck name for use inside quotes in an Anki search. */
    fun escapeQuery(name: String): String =
        name
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("*", "\\*")
            .replace("_", "\\_")

    /** Higher is a better wrong option: shares words and tags with the question, similar answer length. */
    fun distractorScore(
        questionWords: Set<String>,
        questionTags: Set<String>,
        answerLength: Int,
        candidateWords: Set<String>,
        candidateTags: Set<String>,
        candidateAnswerLength: Int,
        noise: Int,
    ): Int =
        candidateWords.intersect(questionWords).size * 10 +
            (if (candidateTags.intersect(questionTags).isNotEmpty()) 15 else 0) -
            Math.abs(candidateAnswerLength - answerLength) / 3 +
            noise
}
