// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Turns the model's JSON answer into checked quiz questions or flashcards.
// Model output is untrusted: code fences are removed, HTML and scripts are stripped, answer indexes are
// range checked and anything malformed is dropped instead of being saved.
package com.ichi2.anki.aigen

import org.json.JSONArray
import org.json.JSONObject

class GenParseException(
    message: String,
) : Exception(message)

data class QuestionDraft(
    val stem: String,
    val options: List<String>,
    val correct: List<Int>,
    val explanation: String,
)

data class CardDraft(
    val front: String,
    val back: String,
    val tags: List<String>,
)

data class Parsed<T>(
    val name: String,
    val items: List<T>,
    val dropped: Int,
)

object GenParser {
    private const val MAX_TEXT = 1000
    private const val MAX_EXPLANATION = 500
    private val scriptBlock = Regex("<(script|style)[^>]*>.*?</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val htmlComment = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val htmlTag = Regex("</?[a-zA-Z][^>]*>")
    private val controlChars = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")
    private val whitespace = Regex("\\s+")
    private val letterPrefix = Regex("^([A-Fa-f])[.):]\\s+")
    private val clozeMarker = Regex("\\{\\{c\\d+::.+?\\}\\}")

    /** Plain single line text: no HTML, no scripts, no control characters. */
    fun clean(
        s: String,
        max: Int = MAX_TEXT,
    ): String =
        s
            .replace(scriptBlock, " ")
            .replace(htmlComment, " ")
            .replace(htmlTag, "")
            .replace(controlChars, "")
            .replace(whitespace, " ")
            .trim()
            .take(max)

    /** Removes ```json fences and any chatter around the JSON. Returns the JSON text. */
    fun extractJson(raw: String): String {
        val t = raw.removePrefix("\uFEFF").trim()
        val obj = t.indexOf('{')
        val arr = t.indexOf('[')
        val useArray = arr >= 0 && (obj < 0 || arr < obj)
        val start = if (useArray) arr else obj
        val end = if (useArray) t.lastIndexOf(']') else t.lastIndexOf('}')
        if (start < 0 || end <= start) throw GenParseException("The model did not return JSON.")
        return t.substring(start, end + 1)
    }

    private fun root(
        raw: String,
        arrayKey: String,
    ): JSONObject {
        val json = extractJson(raw)
        return try {
            if (json.startsWith("[")) JSONObject().put(arrayKey, JSONArray(json)) else JSONObject(json)
        } catch (e: Exception) {
            throw GenParseException("The model returned broken JSON. Try again or use a stronger model.")
        }
    }

    private fun strings(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until a.length()) {
            val v = a.opt(i)
            if (v is String || v is Number) out.add(v.toString())
        }
        return out
    }

    private fun indices(o: JSONObject): List<Int> {
        val found = ArrayList<Int>()
        val arr = o.optJSONArray("correctIndices")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                when (val v = arr.opt(i)) {
                    is Number -> found.add(v.toInt())
                    is String -> v.trim().toIntOrNull()?.let { found.add(it) }
                    else -> Unit
                }
            }
        } else if (o.has("correctIndex")) {
            found.add(o.optInt("correctIndex", -1))
        }
        return found
    }

    fun parseQuiz(raw: String): Parsed<QuestionDraft> {
        val r = root(raw, "questions")
        val arr = r.optJSONArray("questions") ?: r.optJSONArray("items") ?: throw GenParseException("No questions in the answer.")
        val out = ArrayList<QuestionDraft>()
        var dropped = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            val q = if (o == null) null else quizItem(o)
            if (q == null) dropped++ else out.add(q)
        }
        return Parsed(clean(r.optString("title", ""), 80), out, dropped)
    }

    private fun quizItem(o: JSONObject): QuestionDraft? {
        val stem = clean(o.optString("stem", o.optString("question", "")))
        if (stem.isEmpty()) return null
        var options = strings(o.optJSONArray("options"))
        if (options.size > 6) options = options.take(6)
        if (options.size >= 2 && options.all { letterPrefix.containsMatchIn(it.trim()) }) {
            val letters = options.map { letterPrefix.find(it.trim())!!.groupValues[1].uppercase() }
            if (letters == ('A'..'F').take(options.size).map { it.toString() }) {
                options = options.map { it.trim().replace(letterPrefix, "") }
            }
        }
        options = options.map { clean(it, 300) }
        if (options.size < 2 || options.any { it.isEmpty() }) return null
        if (options.map { it.lowercase() }.toSet().size != options.size) return null
        val correct = indices(o).filter { it in options.indices }.distinct().sorted()
        if (correct.isEmpty() || correct.size == options.size) return null
        return QuestionDraft(stem, options, correct, clean(o.optString("explanation", ""), MAX_EXPLANATION))
    }

    /** [cloze] cards must contain at least one {{c1::...}} deletion. */
    fun parseCards(
        raw: String,
        cloze: Boolean,
    ): Parsed<CardDraft> {
        val r = root(raw, "cards")
        val arr = r.optJSONArray("cards") ?: r.optJSONArray("items") ?: throw GenParseException("No cards in the answer.")
        val out = ArrayList<CardDraft>()
        var dropped = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            if (o == null) {
                dropped++
                continue
            }
            val front = clean(o.optString("front", ""))
            val back = clean(o.optString("back", ""))
            val ok = if (cloze) clozeMarker.containsMatchIn(front) else front.isNotEmpty() && back.isNotEmpty()
            if (!ok) {
                dropped++
                continue
            }
            val tags =
                strings(o.optJSONArray("tags"))
                    .map { clean(it, 40).replace(' ', '_').replace(":", "_") }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(5)
            out.add(CardDraft(front, back, tags))
        }
        return Parsed(clean(r.optString("deckSuggestedName", ""), 60), out, dropped)
    }

    /** Writes questions in the quiz text format that Saved quizzes already understands. */
    fun toQuizText(items: List<QuestionDraft>): String {
        val sb = StringBuilder()
        items.forEach { q ->
            sb.append("Q: ").append(q.stem).append('\n')
            q.options.forEachIndexed { i, o ->
                sb
                    .append('A' + i)
                    .append(": ")
                    .append(o)
                    .append('\n')
            }
            sb.append("Answer: ").append(q.correct.joinToString(",") { ('A' + it).toString() }).append('\n')
            if (q.explanation.isNotEmpty()) sb.append("Explanation: ").append(q.explanation).append('\n')
            sb.append('\n')
        }
        return sb.toString()
    }
}
