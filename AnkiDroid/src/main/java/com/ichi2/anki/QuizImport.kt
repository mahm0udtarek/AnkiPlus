// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Reads a quiz from a plain text file:
//
//   Q: Capital of France?
//   A: Berlin
//   B: Paris
//   C: Rome
//   Answer: B
//
// Questions are separated by a blank line. Choices are A to F. The answer is a letter, a number, or the choice text.
// More than one correct answer: "Answer: A,C" (letters, numbers or choice texts, separated by commas).
package com.ichi2.anki

internal object QuizImport {
    data class Item(
        val question: String,
        val choices: List<String>,
        val answers: List<Int>,
        val explanation: String = "",
    ) {
        val answerIndex: Int get() = answers.first()
    }

    sealed class Result {
        data class Ok(
            val items: List<Item>,
        ) : Result()

        data class Error(
            val message: String,
        ) : Result()
    }

    private const val MAX_QUESTIONS = 500

    private val questionLine = Regex("^(?:q|question)\\s*[:.]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val answerLine = Regex("^(?:answer|ans|correct)\\s*[:=]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val explanationLine = Regex("^(?:explanation|why)\\s*[:=]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val choiceLine = Regex("^([A-Fa-f])\\s*[:.)]\\s*(.+)$")

    private fun resolve(
        answer: String,
        choices: List<String>,
    ): Int? {
        val a = answer.trim()
        if (a.length == 1 && a[0].uppercaseChar() in 'A'..'F') {
            val i = a[0].uppercaseChar() - 'A'
            return if (i < choices.size) i else null
        }
        val i = choices.indexOfFirst { it.equals(a, ignoreCase = true) }
        if (i >= 0) return i
        val n = a.toIntOrNull()
        return if (n != null && n in 1..choices.size) n - 1 else null
    }

    private fun resolveAll(
        answer: String,
        choices: List<String>,
    ): List<Int>? {
        resolve(answer, choices)?.let { return listOf(it) }
        val parts = answer.split(',', ';', '\u060C', '+', '&').map { it.trim() }.filter { it.isNotEmpty() }
        val tokens = if (parts.size > 1) parts else answer.trim().split(Regex("\\s+"))
        if (tokens.size < 2) return null
        val found = ArrayList<Int>()
        for (t in tokens) found.add(resolve(t, choices) ?: return null)
        return found.distinct().sorted()
    }

    fun parse(text: String): Result {
        val items = ArrayList<Item>()
        var question: String? = null
        var questionAt = 0
        var answer: String? = null
        var explanation = ""
        val choices = ArrayList<String>()

        fun finish(): String? {
            val q = question ?: return null
            if (choices.size < 2) return "The question at line $questionAt needs at least 2 choices."
            val a = answer ?: return "The question at line $questionAt has no Answer line."
            val idx = resolveAll(a, choices) ?: return "The answer \"$a\" (line $questionAt) is not one of the choices."
            items.add(Item(q, choices.toList(), idx, explanation))
            question = null
            answer = null
            explanation = ""
            choices.clear()
            return null
        }

        text.removePrefix("\uFEFF").lines().forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val no = i + 1
            val qm = questionLine.matchEntire(line)
            val am = answerLine.matchEntire(line)
            val cm = choiceLine.matchEntire(line)
            val em = explanationLine.matchEntire(line)
            val problem: String? =
                when {
                    qm != null && items.size >= MAX_QUESTIONS -> "A quiz can have at most $MAX_QUESTIONS questions."
                    qm != null -> {
                        val err = finish()
                        question = qm.groupValues[1].trim()
                        questionAt = no
                        err
                    }
                    question == null -> "Line $no comes before any \"Q:\" line."
                    em != null -> {
                        explanation = em.groupValues[1].trim().take(500)
                        null
                    }
                    am != null -> {
                        if (answer != null) {
                            "Line $no: this question already has an Answer line."
                        } else {
                            answer = am.groupValues[1].trim()
                            null
                        }
                    }
                    cm != null -> {
                        if (choices.size >= 6) {
                            "Line $no: a question can have at most 6 choices (A to F)."
                        } else {
                            choices.add(cm.groupValues[2].trim())
                            null
                        }
                    }
                    else -> "Line $no is not understood: ${line.take(40)}"
                }
            if (problem != null) return Result.Error(problem)
        }
        finish()?.let { return Result.Error(it) }
        if (items.isEmpty()) return Result.Error("No questions found. Each question starts with a \"Q:\" line.")
        return Result.Ok(items)
    }
}
