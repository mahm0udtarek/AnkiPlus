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

    // ---- Quiz text cleaning, cloze parsing and distractor choice ----

    private val latexBlocks =
        Regex(
            "\\[latex\\].*?\\[/latex\\]|\\[\\$\\$?\\].*?\\[/\\$\\$?\\]|\\\\\\(.*?\\\\\\)|\\\\\\[.*?\\\\\\]",
            RegexOption.DOT_MATCHES_ALL,
        )
    private val soundTags = Regex("\\[sound:[^\\]]*\\]")
    private val lineBreakTags = Regex("(?i)<\\s*(br|/div|/p|/li|/tr)\\s*/?>")
    private val anyTag = Regex("<[^>]*>")

    /** Plain text from a card field: no HTML tags, [sound:] tags or LaTeX, one space between words. */
    fun cleanField(html: String): String =
        html
            .replace(soundTags, " ")
            .replace(latexBlocks, " ")
            .replace(lineBreakTags, " ")
            .replace(anyTag, "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace(Regex("\\s+"), " ")
            .trim()

    data class Cloze(
        val number: Int,
        val answer: String,
        val hint: String?,
    )

    private val clozeRegex = Regex("\\{\\{c(\\d+)::(.*?)(?:::(.*?))?\\}\\}", RegexOption.DOT_MATCHES_ALL)

    fun hasCloze(text: String): Boolean = clozeRegex.containsMatchIn(text)

    /** All cloze deletions in [text], in order. */
    fun clozes(text: String): List<Cloze> =
        clozeRegex
            .findAll(text)
            .map { m ->
                val hint = m.groupValues[3].ifEmpty { null }
                Cloze(m.groupValues[1].toInt(), cleanField(m.groupValues[2]), hint?.let { cleanField(it) })
            }.toList()

    /** The question for cloze [number]: that cloze becomes "[...]" (or "[hint]"), the others show their text. */
    fun clozeStem(
        text: String,
        number: Int,
    ): String =
        cleanField(
            clozeRegex.replace(text) { m ->
                if (m.groupValues[1].toInt() == number) {
                    "[" + (m.groupValues[3].ifEmpty { "..." }) + "]"
                } else {
                    m.groupValues[2]
                }
            },
        )

    enum class Script { ARABIC, LATIN, OTHER }

    /** The script most letters of [text] are written in. */
    fun scriptOf(text: String): Script {
        var arabic = 0
        var latin = 0
        var other = 0
        text.forEach { c ->
            if (!c.isLetter()) return@forEach
            when (Character.UnicodeScript.of(c.code)) {
                Character.UnicodeScript.ARABIC -> arabic++
                Character.UnicodeScript.LATIN -> latin++
                else -> other++
            }
        }
        return when {
            arabic == 0 && latin == 0 && other == 0 -> Script.OTHER
            arabic >= latin && arabic >= other -> Script.ARABIC
            latin >= other -> Script.LATIN
            else -> Script.OTHER
        }
    }

    /**
     * Up to [count] wrong options for [answer], best first. Options are unique ignoring case, differ from the answer,
     * share the answer's script (no Arabic options for an English answer) and have a comparable length.
     * [candidates] must already be ordered best first.
     */
    fun pickDistractors(
        answer: String,
        candidates: List<String>,
        count: Int = 3,
    ): List<String> {
        val seen = HashSet<String>()
        seen.add(answer.trim().lowercase())
        val script = scriptOf(answer)
        val out = ArrayList<String>()
        val comparable = ArrayList<String>()
        val rest = ArrayList<String>()
        for (c in candidates) {
            val t = c.trim()
            if (t.isEmpty() || !seen.add(t.lowercase())) continue
            if (scriptOf(t) != script && script != Script.OTHER) continue
            val ratio = (t.length + 1).toDouble() / (answer.length + 1)
            if (ratio in 0.4..2.5) comparable.add(t) else rest.add(t)
        }
        out.addAll(comparable)
        out.addAll(rest)
        return out.take(count)
    }

    /** "my_quiz_file" becomes "My quiz file". */
    fun prettyTitle(name: String): String {
        val t = name.replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        return if (t.isEmpty()) t else t.replaceFirstChar { it.uppercaseChar() }
    }

    /** "Parent::Child" becomes "Parent › Child" for one-line deck labels. */
    fun deckTrail(name: String): String =
        name
            .split("::")
            .filter { it.isNotBlank() }
            .joinToString(" \u203A ")
            .ifEmpty { name }

    /** Percent of answered questions that were right, 0 when nothing was answered. */
    fun accuracyPercent(
        right: Int,
        answered: Int,
    ): Int = if (answered <= 0) 0 else right * 100 / answered

    /** A question split around a block of CLI text: [before] and [after] are plain question text. */
    data class CliSplit(
        val before: String,
        val code: String,
        val after: String,
    )

    private val cliPrompt = Regex("^\\s*[\\w.-]+(\\((config|conf)[\\w-]*\\))?[#>]\\s*\\S")
    private val cliKeyword =
        Regex(
            "^\\s*(config(ure)?|interface|int|ip|ipv6|no|hostname|router|access-list|show|enable|exit|end|vlan|" +
                "switchport|network|description|line|username|crypto|permit|deny|shutdown|spanning-tree|" +
                "channel-group|service|banner|copy|write|debug|ping|traceroute)\\b",
            RegexOption.IGNORE_CASE,
        )
    private val cliCidr = Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\s*/\\s*\\d{1,2}\\b")

    private fun isCliLine(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        if (cliPrompt.containsMatchIn(t)) return true
        if (cliCidr.containsMatchIn(t) && t.length <= 60 && !t.endsWith("?")) return true
        return cliKeyword.containsMatchIn(t) && !t.endsWith("?") && t.split(Regex("\\s+")).size <= 14
    }

    /**
     * Finds a block of router/switch style commands inside [question] (several lines, or several
     * statements separated by `;`) and returns the text before it, the block, and the text after it.
     * Returns null for ordinary questions.
     */
    fun splitCli(question: String): CliSplit? {
        var lines = question.lines()
        if (lines.size == 1 && question.contains(';')) {
            val parts = question.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.count { isCliLine(it) } >= 2) lines = parts
        }
        val tech = lines.indices.filter { isCliLine(lines[it]) }
        if (tech.isEmpty()) return null
        val first = tech.first()
        val last = tech.last()
        if (tech.size < 2 && !cliPrompt.containsMatchIn(lines[first])) return null
        val before = lines.subList(0, first).joinToString("\n").trim()
        val code = lines.subList(first, last + 1).joinToString("\n").trimEnd()
        val after = lines.subList(last + 1, lines.size).joinToString("\n").trim()
        return CliSplit(before, code, after)
    }
}
