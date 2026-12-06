// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Runs the batches one after another, validates each answer and merges the results.
// If a later batch fails, what was already generated is kept and the error is reported next to it.
package com.ichi2.anki.aigen

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class GenOutput(
    val name: String,
    val questions: List<QuestionDraft>,
    val cards: List<CardDraft>,
    val dropped: Int,
    /** Set when the run stopped early or some batches failed. */
    val warning: String?,
)

class GenRunner(
    private val client: AiClient,
) {
    suspend fun run(
        options: GenOptions,
        chunks: List<Chunk>,
        images: Map<Int, ByteArray>,
        onProgress: (String) -> Unit,
    ): GenOutput {
        val questions = ArrayList<QuestionDraft>()
        val cards = ArrayList<CardDraft>()
        var name = ""
        var dropped = 0
        var failed = 0
        var warning: String? = null
        val system = GenPlan.systemPrompt(options)
        val cloze = options.type == OutType.CLOZE

        for ((i, chunk) in chunks.withIndex()) {
            currentCoroutineContext().ensureActive()
            val count = options.count?.let { GenPlan.countFor(it, i, chunks.size) }
            if (count == 0) continue
            val pics = chunk.imagePages.mapNotNull { images[it] }
            if (chunk.text.isBlank() && pics.isEmpty()) continue
            onProgress(
                "Analyzing ${chunk.label} (${i + 1} of ${chunks.size})\u2026 Generating ${if (options.type == OutType.QUIZ) "questions" else "cards"}\u2026",
            )
            try {
                val reply =
                    client.complete(
                        system = system,
                        user = GenPlan.userPrompt(options, chunk, count, pics.isNotEmpty()),
                        jpegPages = pics,
                        onRetry = { onProgress("The provider asked us to slow down. Retrying in $it s\u2026") },
                    )
                if (options.type == OutType.QUIZ) {
                    val p = GenParser.parseQuiz(reply.text)
                    questions.addAll(p.items)
                    dropped += p.dropped
                    if (name.isEmpty()) name = p.name
                } else {
                    val p = GenParser.parseCards(reply.text, cloze)
                    cards.addAll(p.items)
                    dropped += p.dropped
                    if (name.isEmpty()) name = p.name
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GenParseException) {
                failed++
                warning = "${chunk.label}: ${e.message}"
            } catch (e: AiException) {
                if (questions.isEmpty() && cards.isEmpty()) throw e
                warning = "Stopped at ${chunk.label}: ${e.message}"
                break
            }
        }
        if (questions.isEmpty() && cards.isEmpty()) {
            throw AiException(warning ?: "The model did not produce any usable items. Try another model or page range.")
        }
        if (failed > 0 && warning != null) warning = "$failed batch(es) could not be read. Last problem: $warning"
        val uniqueQ = questions.distinctBy { it.stem.lowercase() }
        val uniqueC = cards.distinctBy { it.front.lowercase() }
        val limit = options.count ?: Int.MAX_VALUE
        return GenOutput(name, uniqueQ.take(limit), uniqueC.take(limit), dropped, warning)
    }
}
