// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Saves imported quizzes and the progress made in them as small files in the app's private storage.
// This never touches the Anki collection.
package com.ichi2.anki

import java.io.File

class QuizStore(
    private val dir: File,
) {
    data class Run(
        val time: Long,
        val score: Int,
        val total: Int,
    )

    /**
     * [results] has one character per answered question, in order: '1' right, '0' wrong.
     * Its length is therefore the number of questions answered so far.
     */
    data class Meta(
        val id: String,
        val name: String,
        val total: Int,
        val results: String,
        val history: List<Run>,
    ) {
        val answered get() = results.length
        val inProgress get() = results.isNotEmpty() && results.length < total
        val score get() = results.count { it == '1' }
        val wrongIndexes get() = results.indices.filter { results[it] == '0' }
    }

    private fun textFile(id: String) = File(dir, "$id.quiz")

    private fun metaFile(id: String) = File(dir, "$id.meta")

    private fun clean(s: String) = s.replace('\n', ' ').replace('\r', ' ').trim()

    private fun write(m: Meta) {
        dir.mkdirs()
        val sb = StringBuilder()
        sb.append("name=").append(clean(m.name)).append('\n')
        sb.append("total=").append(m.total).append('\n')
        sb.append("results=").append(m.results).append('\n')
        m.history.forEach { sb.append("run=").append(it.time).append(',').append(it.score).append(',').append(it.total).append('\n') }
        metaFile(m.id).writeText(sb.toString(), Charsets.UTF_8)
    }

    fun meta(id: String): Meta? {
        val f = metaFile(id)
        if (!f.isFile) return null
        var name = id
        var total = 0
        var results = ""
        val runs = ArrayList<Run>()
        f.readLines(Charsets.UTF_8).forEach { line ->
            val key = line.substringBefore('=')
            val v = line.substringAfter('=', "")
            when (key) {
                "name" -> name = v
                "total" -> total = v.toIntOrNull() ?: 0
                "results" -> results = v.filter { it == '0' || it == '1' }
                "run" -> {
                    val p = v.split(',')
                    if (p.size == 3) {
                        val t = p[0].toLongOrNull()
                        val s = p[1].toIntOrNull()
                        val n = p[2].toIntOrNull()
                        if (t != null && s != null && n != null) runs.add(Run(t, s, n))
                    }
                }
            }
        }
        return Meta(id, name, total, results.take(total), runs)
    }

    /** Most recently used first. */
    fun list(): List<Meta> =
        (dir.listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".meta") }
            .sortedByDescending { it.lastModified() }
            .mapNotNull { meta(it.name.removeSuffix(".meta")) }
            .filter { textFile(it.id).isFile }

    /** Picks a name that is not used yet: "Quiz", "Quiz (2)", ... */
    fun uniqueName(wanted: String): String {
        val base = clean(wanted).ifEmpty { "Quiz" }
        val used = list().map { it.name }.toSet()
        if (base !in used) return base
        var n = 2
        while ("$base ($n)" in used) n++
        return "$base ($n)"
    }

    fun save(
        name: String,
        text: String,
        total: Int,
    ): String {
        dir.mkdirs()
        var id: String
        var n = System.currentTimeMillis()
        do {
            id = "q$n"
            n++
        } while (metaFile(id).exists())
        textFile(id).writeText(text, Charsets.UTF_8)
        write(Meta(id, uniqueName(name), total, "", emptyList()))
        return id
    }

    fun loadText(id: String): String? = textFile(id).takeIf { it.isFile }?.readText(Charsets.UTF_8)

    /** Saves one answer. Answering the last question also adds the finished run to the score history. */
    fun recordAnswer(
        id: String,
        index: Int,
        correct: Boolean,
        now: Long = System.currentTimeMillis(),
    ) {
        val m = meta(id) ?: return
        if (index < 0 || index >= m.total || index > m.results.length) return
        val updated = m.copy(results = m.results.take(index) + (if (correct) '1' else '0'))
        val completed = updated.results.length == updated.total && index == updated.total - 1
        write(if (completed) updated.copy(history = (updated.history + Run(now, updated.score, updated.total)).takeLast(50)) else updated)
    }

    /** Forget the answers so the quiz starts again from question 1. The score history stays. */
    fun reset(id: String) {
        val m = meta(id) ?: return
        write(m.copy(results = ""))
    }

    fun rename(
        id: String,
        newName: String,
    ) {
        val m = meta(id) ?: return
        val clean = clean(newName)
        if (clean.isEmpty()) return
        val taken = list().filter { it.id != id }.map { it.name }.toSet()
        var name = clean
        var n = 2
        while (name in taken) name = "$clean (${n++})"
        write(m.copy(name = name))
    }

    fun delete(id: String) {
        textFile(id).delete()
        metaFile(id).delete()
    }
}
