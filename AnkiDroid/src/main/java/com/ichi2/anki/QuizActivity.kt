// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Quiz mode: multiple choice questions built from the answers of other cards.
package com.ichi2.anki

import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Html
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.toColorInt
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.utils.openInputStreamSafe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class QuizActivity : AppCompatActivity() {
    private data class Q(
        val question: String,
        val answer: String,
        val did: Long = 0L,
        val parent: String = "",
        val tags: Set<String> = emptySet(),
        val qw: Set<String> = emptySet(),
        val choices: List<String> = emptyList(),
        val correctIdx: List<Int> = emptyList(),
    )

    // Fills carry white text, so they use darker shades (WCAG AA 4.5:1 against white).
    private val accent = "#0879BE".toColorInt()
    private val good = "#1A7F37".toColorInt()
    private val bad = "#C93A3A".toColorInt()

    // Text drawn on the card follows the light/dark aware stat colours.
    private val accentText get() =
        androidx.core.content.ContextCompat
            .getColor(this, R.color.ankiplus_stat_blue)
    private val goodText get() =
        androidx.core.content.ContextCompat
            .getColor(this, R.color.ankiplus_stat_green)
    private lateinit var root: LinearLayout
    private lateinit var title: TextView
    private lateinit var questionView: TextView
    private lateinit var questionCard: MaterialCardView
    private lateinit var optionsBox: LinearLayout
    private lateinit var resultView: TextView
    private var pool: List<Q> = emptyList()
    private var order: List<Q> = emptyList()
    private var index = 0
    private var score = 0
    private var query = ""
    private var loadJob: Job? = null
    private var distMap: Map<Q, List<String>> = emptyMap()
    private lateinit var nextButton: MaterialButton
    private lateinit var checkButton: MaterialButton
    private var onCheck: (() -> Unit)? = null
    private lateinit var scroller: ScrollView
    private var imported: List<Q> = emptyList()
    private var savedId: String? = null
    private val store by lazy { QuizStore(java.io.File(filesDir, "quizzes")) }
    private val pickFile =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importFrom(uri)
        }

    private fun plain(html: String): String = Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString().trim()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun themeColor(
        attr: Int,
        fallback: Int,
    ): Int = MaterialColors.getColor(this, attr, fallback)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val surface =
            androidx.core.content.ContextCompat
                .getColor(this, R.color.ankiplus_card)
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        title =
            TextView(this).apply {
                textSize = 14f
                setTextColor(accentText)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        questionView =
            TextView(this).apply {
                textSize = 22f
                setTextColor(onSurface)
                gravity = Gravity.CENTER
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                setPadding(dp(20), dp(36), dp(20), dp(36))
            }
        questionCard =
            MaterialCardView(this).apply {
                radius = dp(28).toFloat()
                cardElevation = dp(6).toFloat()
                setCardBackgroundColor(surface)
                addView(questionView)
                layoutParams =
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(12)
                        bottomMargin = dp(24)
                    }
            }
        androidx.core.view.ViewCompat
            .setAccessibilityHeading(title, true)
        optionsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultView =
            TextView(this).apply {
                textSize = 16f
                gravity = Gravity.CENTER
                setPadding(0, dp(16), 0, 0)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        nextButton =
            button(getString(R.string.ankiplus_quiz_next), true) {
                index++
                show()
            }.apply {
                visibility = View.GONE
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
            }
        checkButton =
            button(getString(R.string.ankiplus_quiz_check), true) { onCheck?.invoke() }.apply {
                visibility = View.GONE
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
            }
        root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(40), dp(20), dp(20))
                addView(title)
                addView(questionCard)
                addView(optionsBox)
                addView(resultView)
                addView(checkButton)
                addView(nextButton)
            }
        scroller =
            ScrollView(this).apply {
                fitsSystemWindows = true
                setBackgroundColor(
                    androidx.core.content.ContextCompat
                        .getColor(this@QuizActivity, R.color.ankiplus_bg),
                )
                addView(root)
            }
        setContentView(scroller)
        val uri = intent?.data
        if (uri != null) importFrom(uri) else chooseDeck()
    }

    private fun chooseDeck() {
        title.setText(R.string.ankiplus_quiz)
        questionView.setText(R.string.ankiplus_quiz_choose_deck)
        resultView.text = ""
        optionsBox.removeAllViews()
        lifecycleScope.launch {
            val decks = withCol { decks.allNamesAndIds(skipEmptyDefault = true, includeFiltered = false) }
            optionsBox.removeAllViews()
            optionsBox.addView(button(getString(R.string.ankiplus_quiz_all_decks), true) { start("") })
            optionsBox.addView(button(getString(R.string.ankiplus_quiz_import), false) { pickFile.launch(arrayOf("*/*")) })
            addSavedQuizzes()
            decks.forEach { d ->
                optionsBox.addView(button(d.name, false) { start("deck:\"${AnkiPlusLogic.escapeQuery(d.name)}\"") })
            }
        }
    }

    private fun addSavedQuizzes() {
        val saved = store.list()
        if (saved.isEmpty()) return
        optionsBox.addView(
            TextView(this).apply {
                setText(R.string.ankiplus_quiz_saved)
                textSize = 14f
                setTextColor(accentText)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, dp(8), 0, dp(8))
                androidx.core.view.ViewCompat
                    .setAccessibilityHeading(this, true)
            },
        )
        saved.forEach { m ->
            val status =
                when {
                    m.inProgress -> getString(R.string.ankiplus_quiz_status_progress, m.answered, m.total)
                    m.history.isNotEmpty() -> m.history.last().let { getString(R.string.ankiplus_quiz_status_last, it.score, it.total) }
                    else -> getString(R.string.ankiplus_quiz_status_new, m.total)
                }
            optionsBox.addView(button("${m.name}\n$status", false) { openSaved(m.id) })
        }
    }

    private fun openSaved(id: String) {
        val m = store.meta(id) ?: return chooseDeck()
        val text = store.loadText(id)
        val result = if (text == null) null else QuizImport.parse(text)
        if (result !is QuizImport.Result.Ok) {
            AlertDialog
                .Builder(this)
                .setMessage(R.string.ankiplus_quiz_read_failed)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val items = result.items.map { Q(it.question, it.choices[it.answerIndex], choices = it.choices, correctIdx = it.answers) }
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        if (m.inProgress && m.answered < items.size) {
            labels.add(getString(R.string.ankiplus_quiz_resume, m.answered + 1))
            actions.add { playSaved(id, items, m.answered) }
        }
        labels.add(getString(R.string.ankiplus_quiz_start_over))
        actions.add {
            store.reset(id)
            playSaved(id, items, 0)
        }
        labels.add(getString(R.string.ankiplus_quiz_rename))
        actions.add { askRename(id, m.name) }
        labels.add(getString(R.string.ankiplus_quiz_delete))
        actions.add { askDelete(id, m.name) }
        AlertDialog
            .Builder(this)
            .setTitle(m.name)
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askRename(
        id: String,
        current: String,
    ) {
        val input = EditText(this).apply { setText(current) }
        AlertDialog
            .Builder(this)
            .setTitle(R.string.ankiplus_quiz_rename)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                store.rename(id, input.text.toString())
                chooseDeck()
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askDelete(
        id: String,
        name: String,
    ) {
        AlertDialog
            .Builder(this)
            .setTitle(getString(R.string.ankiplus_quiz_delete_confirm, name))
            .setPositiveButton(R.string.ankiplus_quiz_delete) { _, _ ->
                store.delete(id)
                chooseDeck()
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun playSaved(
        id: String,
        items: List<Q>,
        from: Int,
    ) {
        savedId = id
        imported = items
        order = items
        index = from
        score = store.meta(id)?.score ?: 0
        show()
    }

    private fun displayName(uri: Uri): String {
        val fromProvider =
            try {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (e: Exception) {
                null
            }
        val raw = fromProvider ?: uri.lastPathSegment?.substringAfterLast('/') ?: ""
        return raw.substringBeforeLast('.', raw).trim().ifEmpty { getString(R.string.ankiplus_quiz) }
    }

    private fun importFrom(uri: Uri) {
        title.setText(R.string.ankiplus_quiz_loading)
        optionsBox.removeAllViews()
        lifecycleScope.launch {
            val text =
                withContext(Dispatchers.IO) {
                    try {
                        contentResolver.openInputStreamSafe(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    } catch (e: Exception) {
                        null
                    }
                }
            val result =
                if (text == null) {
                    QuizImport.Result.Error(getString(R.string.ankiplus_quiz_read_failed))
                } else {
                    QuizImport.parse(text)
                }
            when (result) {
                is QuizImport.Result.Ok -> {
                    val items =
                        result.items.map {
                            Q(it.question, it.choices[it.answerIndex], choices = it.choices, correctIdx = it.answers)
                        }
                    val id = store.save(displayName(uri), text ?: "", items.size)
                    playSaved(id, items, 0)
                }
                is QuizImport.Result.Error -> {
                    title.setText(R.string.ankiplus_quiz)
                    questionView.setText(R.string.ankiplus_quiz_import_failed)
                    resultView.text = result.message
                    resultView.setTextColor(bad)
                    optionsBox.removeAllViews()
                    optionsBox.addView(button(getString(R.string.ankiplus_quiz_choose_another), true) { chooseDeck() })
                }
            }
        }
    }

    private fun startImported() {
        savedId?.let { store.reset(it) }
        index = 0
        score = 0
        order = imported
        show()
    }

    private fun start(deckQuery: String) {
        query = deckQuery
        imported = emptyList()
        savedId = null
        index = 0
        score = 0
        title.setText(R.string.ankiplus_quiz_loading)
        optionsBox.removeAllViews()
        loadJob?.cancel()
        loadJob =
            lifecycleScope.launch {
                val cards =
                    withCol {
                        val ids = findCards(query).shuffled().take(300)
                        ids.mapNotNull { id ->
                            try {
                                val card = getCard(id)
                                val note = getNote(card.nid)
                                val deckName = decks.name(card.did)
                                // only the first template (forward card) matches fields 1 and 2; skip reverse/extra cards
                                if (card.ord != 0 || note.fields.size < 2) return@mapNotNull null
                                val f = note.fields
                                val raw = f[0] + f[1]
                                if (raw.contains("{{c") ||
                                    Regex("(?i)<img|<object|<audio|<video|\\[sound|<embed|<br|<div|<p>|<ul|<ol|<table").containsMatchIn(raw)
                                ) {
                                    null
                                } else {
                                    val qq = plain(f[0])
                                    val aa = plain(f[1])
                                    if (qq.contains('\n') || aa.contains('\n') || qq.length > 120 || aa.length > 60 ||
                                        aa.contains('\uFFFC')
                                    ) {
                                        null
                                    } else {
                                        Q(
                                            qq,
                                            aa,
                                            card.did,
                                            deckName.substringBeforeLast("::", deckName),
                                            note.tags.map { it.lowercase() }.toSet(),
                                            AnkiPlusLogic.words(qq),
                                        )
                                    }
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                null
                            }
                        }
                    }
                pool = cards.filter { it.question.isNotEmpty() && it.answer.isNotEmpty() }.distinctBy { it.answer }
                if (pool.size < 4) {
                    title.setText(R.string.ankiplus_quiz)
                    questionView.setText(R.string.ankiplus_quiz_need_cards)
                    optionsBox.removeAllViews()
                    optionsBox.addView(button(getString(R.string.ankiplus_quiz_choose_another), true) { chooseDeck() })
                    return@launch
                }
                val built =
                    withContext(Dispatchers.Default) {
                        val m = HashMap<Q, List<String>>()
                        val ord =
                            pool
                                .shuffled()
                                .filter { q ->
                                    val d = distractors(q)
                                    if (d.size >= 3) m[q] = d
                                    d.size >= 3
                                }.take(10)
                        ord to m
                    }
                order = built.first
                distMap = built.second
                if (order.isEmpty()) {
                    title.setText(R.string.ankiplus_quiz)
                    questionView.setText(R.string.ankiplus_quiz_not_enough)
                    optionsBox.removeAllViews()
                    optionsBox.addView(button(getString(R.string.ankiplus_quiz_choose_another), true) { chooseDeck() })
                    return@launch
                }
                show()
            }
    }

    private fun distractors(q: Q): List<String> =
        pool
            .filter { it.answer != q.answer && it.parent == q.parent }
            .map {
                val score =
                    AnkiPlusLogic.distractorScore(
                        q.qw,
                        q.tags,
                        q.answer.length,
                        it.qw,
                        it.tags,
                        it.answer.length,
                        (Math.random() * 4).toInt(),
                    )
                it to score
            }.sortedByDescending { it.second }
            .take(3)
            .map { it.first.answer }

    private fun show() {
        optionsBox.removeAllViews()
        nextButton.visibility = View.GONE
        checkButton.visibility = View.GONE
        onCheck = null
        scroller.scrollTo(0, 0)
        if (index >= order.size) {
            title.setText(R.string.ankiplus_quiz_finished)
            questionView.text = getString(R.string.ankiplus_quiz_score, score, order.size)
            resultView.text = ""
            savedId?.let { id ->
                val wrong = store.meta(id)?.wrongIndexes.orEmpty()
                if (wrong.isNotEmpty()) {
                    val lines = wrong.map { "${it + 1}. ${order.getOrNull(it)?.question.orEmpty()}" }
                    resultView.text = (listOf(getString(R.string.ankiplus_quiz_missed_list)) + lines).joinToString("\n")
                    resultView.setTextColor(bad)
                }
            }
            optionsBox.addView(
                button(getString(R.string.ankiplus_quiz_play_again), true) {
                    if (imported.isNotEmpty()) startImported() else start(query)
                },
            )
            optionsBox.addView(button(getString(R.string.ankiplus_quiz_choose_deck_button), false) { chooseDeck() })
            optionsBox.addView(button(getString(R.string.ankiplus_quiz_close), false) { finish() })
            return
        }
        val q = order[index]
        title.text = getString(R.string.ankiplus_quiz_question_n_of_m, index + 1, order.size)
        questionView.text = q.question
        resultView.text = ""
        if (q.correctIdx.size > 1) {
            showMulti(q)
            return
        }
        val options = if (q.choices.isNotEmpty()) q.choices else ((distMap[q] ?: emptyList()) + q.answer).shuffled()
        options.forEach { opt ->
            val b = button(opt, false) { }
            b.setOnClickListener {
                val ok = opt == q.answer
                if (ok) score++
                savedId?.let { store.recordAnswer(it, index, ok) }
                resultView.text =
                    if (ok) getString(R.string.ankiplus_quiz_correct) else getString(R.string.ankiplus_quiz_answer_was, q.answer)
                resultView.setTextColor(if (ok) goodText else bad)
                for (i in 0 until optionsBox.childCount) {
                    val v = optionsBox.getChildAt(i) as MaterialButton
                    v.isEnabled = false
                    val isAnswer = v.text.toString() == q.answer
                    if (isAnswer || v === b) {
                        v.backgroundTintList = ColorStateList.valueOf(if (isAnswer) good else bad)
                        v.setTextColor(Color.WHITE)
                    }
                }
                val last = index + 1 >= order.size
                nextButton.setText(if (last) R.string.ankiplus_quiz_finish else R.string.ankiplus_quiz_next)
                nextButton.visibility = View.VISIBLE
                scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
            }
            optionsBox.addView(b)
        }
    }

    private fun showMulti(q: Q) {
        val correct = q.correctIdx.toSet()
        val selected = HashSet<Int>()
        resultView.text = getString(R.string.ankiplus_quiz_choose_n, correct.size)
        resultView.setTextColor(accentText)
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val cardFill =
            androidx.core.content.ContextCompat
                .getColor(this, R.color.ankiplus_card)
        q.choices.forEachIndexed { i, opt ->
            val b = button(opt, false) { }
            b.setOnClickListener {
                if (!selected.add(i)) selected.remove(i)
                val on = i in selected
                b.text = if (on) "\u2713 $opt" else opt
                b.backgroundTintList = ColorStateList.valueOf(if (on) accent else cardFill)
                b.setTextColor(if (on) Color.WHITE else onSurface)
                checkButton.isEnabled = selected.isNotEmpty()
            }
            optionsBox.addView(b)
        }
        checkButton.isEnabled = false
        checkButton.visibility = View.VISIBLE
        onCheck = {
            val exact = selected == correct
            if (exact) score++
            savedId?.let { store.recordAnswer(it, index, exact) }
            resultView.text =
                if (exact) {
                    getString(R.string.ankiplus_quiz_correct)
                } else {
                    getString(R.string.ankiplus_quiz_answer_was, correct.sorted().joinToString(", ") { q.choices[it] })
                }
            resultView.setTextColor(if (exact) goodText else bad)
            for (i in 0 until optionsBox.childCount) {
                val v = optionsBox.getChildAt(i) as MaterialButton
                v.isEnabled = false
                val isCorrect = i in correct
                val isPicked = i in selected
                v.text = if (isCorrect && !isPicked) getString(R.string.ankiplus_quiz_missed, q.choices[i]) else q.choices[i]
                when {
                    isCorrect && isPicked -> {
                        v.backgroundTintList = ColorStateList.valueOf(good)
                        v.setTextColor(Color.WHITE)
                    }
                    isPicked -> {
                        v.backgroundTintList = ColorStateList.valueOf(bad)
                        v.setTextColor(Color.WHITE)
                    }
                    isCorrect -> {
                        v.backgroundTintList = ColorStateList.valueOf(cardFill)
                        v.strokeColor = ColorStateList.valueOf(good)
                        v.strokeWidth = dp(5)
                        v.setTextColor(goodText)
                    }
                    else -> {
                        v.backgroundTintList = ColorStateList.valueOf(cardFill)
                        v.setTextColor(onSurface)
                    }
                }
            }
            checkButton.visibility = View.GONE
            nextButton.setText(if (index + 1 >= order.size) R.string.ankiplus_quiz_finish else R.string.ankiplus_quiz_next)
            nextButton.visibility = View.VISIBLE
            scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun button(
        text: String,
        filled: Boolean,
        onClick: (View) -> Unit,
    ): MaterialButton {
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        return MaterialButton(this).apply {
            this.text = text
            isAllCaps = false
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textSize = 16f
            cornerRadius = dp(18)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(56)
            if (filled) {
                backgroundTintList = ColorStateList.valueOf(accent)
                setTextColor(Color.WHITE)
            } else {
                backgroundTintList =
                    ColorStateList.valueOf(
                        androidx.core.content.ContextCompat
                            .getColor(this@QuizActivity, R.color.ankiplus_card),
                    )
                setTextColor(onSurface)
                strokeColor = ColorStateList.valueOf(accent)
                strokeWidth = dp(2)
            }
            layoutParams =
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            setOnClickListener { onClick(it) }
        }
    }
}
