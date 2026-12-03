// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Quiz mode: multiple choice questions built from the answers of other cards.
package com.ichi2.anki

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Html
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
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
import com.google.android.material.progressindicator.LinearProgressIndicator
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
        val explanation: String = "",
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
    private lateinit var explanationView: TextView
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var prevButton: MaterialButton
    private lateinit var flagButton: MaterialButton
    private val picks = HashMap<Int, Set<Int>>()
    private val shown = HashMap<Int, List<String>>()
    private val outcomes = HashMap<Int, Boolean>()
    private val flags = HashSet<Int>()
    private var retrying = false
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
                textDirection = View.TEXT_DIRECTION_ANY_RTL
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
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                setPadding(0, dp(16), 0, 0)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        explanationView =
            TextView(this).apply {
                textSize = 15f
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                setTextColor(onSurface)
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(16).toFloat()
                        setColor("#1F808080".toColorInt())
                    }
                setPadding(dp(16), dp(12), dp(16), dp(12))
                visibility = View.GONE
                layoutParams =
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(10)
                    }
            }
        progressBar =
            LinearProgressIndicator(this).apply {
                max = 100
                trackThickness = dp(4)
                trackCornerRadius = dp(2)
                setIndicatorColor(accentText)
                visibility = View.GONE
            }
        flagButton =
            button(getString(R.string.ankiplus_quiz_flag), false) { toggleFlag() }.apply {
                visibility = View.GONE
                minHeight = dp(40)
                textSize = 13f
                (layoutParams as LinearLayout.LayoutParams).apply {
                    width = LinearLayout.LayoutParams.WRAP_CONTENT
                    bottomMargin = 0
                }
            }
        prevButton =
            button(getString(R.string.ankiplus_quiz_previous), false) {
                if (index > 0) {
                    index--
                    show()
                }
            }.apply {
                visibility = View.GONE
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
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
        val titleRow =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                title.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(title)
                addView(flagButton)
            }
        root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(40), dp(20), dp(20))
                addView(titleRow)
                addView(progressBar)
                addView(questionCard)
                addView(optionsBox)
                addView(resultView)
                addView(explanationView)
                addView(checkButton)
                addView(nextButton)
                addView(prevButton)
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
        saved.forEach { m -> optionsBox.addView(savedCard(m)) }
    }

    private fun savedCard(m: QuizStore.Meta): View {
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val finished = m.answered >= m.total && m.total > 0
        val status =
            when {
                m.inProgress -> getString(R.string.ankiplus_quiz_status_progress, m.answered, m.total)
                finished -> getString(R.string.ankiplus_quiz_status_progress, m.answered, m.total)
                else -> getString(R.string.ankiplus_quiz_status_new, m.total)
            }
        val titleView =
            TextView(this).apply {
                text = AnkiPlusLogic.prettyTitle(m.name)
                textSize = 17f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(onSurface)
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                gravity = Gravity.START
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
        val statusView =
            TextView(this).apply {
                text = status
                textSize = 13f
                setTextColor(onSurface)
                alpha = 0.75f
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                gravity = Gravity.START
                setPadding(0, dp(4), 0, dp(8))
            }
        val bar =
            LinearProgressIndicator(this).apply {
                max = 100
                trackThickness = dp(6)
                trackCornerRadius = dp(3)
                setIndicatorColor(accentText)
                progress = if (m.total <= 0) 0 else m.answered * 100 / m.total
            }
        val left =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(titleView)
                addView(statusView)
                addView(bar)
            }
        if (m.answered > 0) {
            val pct = AnkiPlusLogic.accuracyPercent(m.score, m.answered)
            val strong = pct >= 70
            left.addView(
                TextView(this).apply {
                    text = getString(R.string.ankiplus_quiz_accuracy, pct)
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor((if (strong) "#86EFAC" else "#FFB4AB").toColorInt())
                    background =
                        GradientDrawable().apply {
                            cornerRadius = dp(12).toFloat()
                            setColor((if (strong) "#143829" else "#3B1D22").toColorInt())
                        }
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    layoutParams =
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(10)
                        }
                },
            )
        }
        val more =
            TextView(this).apply {
                setText(R.string.ankiplus_quiz_more_glyph)
                textSize = 24f
                gravity = Gravity.CENTER
                setTextColor(onSurface)
                contentDescription = getString(R.string.ankiplus_quiz_more)
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                setOnClickListener { v ->
                    PopupMenu(this@QuizActivity, v).apply {
                        menu.add(0, 1, 0, R.string.ankiplus_quiz_restart)
                        menu.add(0, 2, 1, R.string.ankiplus_quiz_rename)
                        menu.add(0, 3, 2, R.string.ankiplus_quiz_delete)
                        setOnMenuItemClickListener { item ->
                            when (item.itemId) {
                                1 -> openSaved(m.id, restart = true)
                                2 -> askRename(m.id, m.name)
                                else -> askDelete(m.id, m.name)
                            }
                            true
                        }
                    }.show()
                }
            }
        val row =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(16), dp(14), dp(4), dp(14))
                addView(left)
                addView(more)
            }
        return MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            strokeWidth = dp(1)
            strokeColor = "#1F808080".toColorInt()
            setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(this@QuizActivity, R.color.ankiplus_card))
            isClickable = true
            isFocusable = true
            contentDescription = "${titleView.text}, $status"
            setOnClickListener { openSaved(m.id, restart = false) }
            layoutParams =
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            addView(row)
        }
    }

    /** Opens a saved quiz at its next unanswered question, without asking anything. */
    private fun openSaved(
        id: String,
        restart: Boolean,
    ) {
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
        val items = toQuestions(result.items)
        val from =
            if (!restart && m.inProgress && m.answered < items.size) {
                m.answered
            } else {
                store.reset(id)
                0
            }
        playSaved(id, items, from)
    }

    private fun toQuestions(items: List<QuizImport.Item>): List<Q> =
        items.map {
            Q(
                it.question,
                it.choices[it.answerIndex],
                choices = it.choices,
                correctIdx = it.answers,
                explanation = it.explanation,
            )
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
        resetSession()
        show()
    }

    private fun resetSession() {
        picks.clear()
        shown.clear()
        outcomes.clear()
        flags.clear()
        retrying = false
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
        // Only a label: it never becomes a file name. Drop path parts and control characters anyway.
        val safe =
            raw
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .filter { !it.isISOControl() }
                .substringBeforeLast('.')
                .trim()
                .take(80)
        return safe.ifEmpty { getString(R.string.ankiplus_quiz) }
    }

    /** Reads a quiz file as text, giving up on anything larger than [MAX_QUIZ_CHARS]. */
    private fun readCapped(uri: Uri): String? {
        val reader = contentResolver.openInputStreamSafe(uri)?.bufferedReader(Charsets.UTF_8) ?: return null
        return reader.use {
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                if (sb.length + n > MAX_QUIZ_CHARS) return@use null
                sb.append(buf, 0, n)
            }
            sb.toString().replace("\u0000", "")
        }
    }

    private fun importFrom(uri: Uri) {
        title.setText(R.string.ankiplus_quiz_loading)
        optionsBox.removeAllViews()
        lifecycleScope.launch {
            val text =
                withContext(Dispatchers.IO) {
                    try {
                        readCapped(uri)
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
                    val items = toQuestions(result.items)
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
        resetSession()
        show()
    }

    private fun start(deckQuery: String) {
        query = deckQuery
        imported = emptyList()
        savedId = null
        index = 0
        score = 0
        resetSession()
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
                                if (note.fields.size < 2) return@mapNotNull null
                                val f = note.fields
                                val tags = note.tags.map { it.lowercase() }.toSet()
                                val parent = deckName.substringBeforeLast("::", deckName)
                                if (AnkiPlusLogic.hasCloze(f[0])) {
                                    val c = AnkiPlusLogic.clozes(f[0]).firstOrNull { it.number == card.ord + 1 }
                                    val stem = AnkiPlusLogic.clozeStem(f[0], card.ord + 1)
                                    if (c == null || c.answer.isEmpty() || stem.length > 200 || c.answer.length > 60) {
                                        null
                                    } else {
                                        Q(stem, c.answer, card.did, parent, tags, AnkiPlusLogic.words(stem))
                                    }
                                } else if (card.ord != 0 ||
                                    Regex("(?i)<img|<object|<video|<embed|<table").containsMatchIn(f[0] + f[1])
                                ) {
                                    // only the first template (forward card) matches fields 1 and 2; skip reverse/extra and media cards
                                    null
                                } else {
                                    val qq = AnkiPlusLogic.cleanField(plain(f[0]))
                                    val aa = AnkiPlusLogic.cleanField(plain(f[1]))
                                    if (qq.length > 120 || aa.length > 60 || aa.contains('\uFFFC')) {
                                        null
                                    } else {
                                        Q(qq, aa, card.did, parent, tags, AnkiPlusLogic.words(qq))
                                    }
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                null
                            }
                        }
                    }
                pool =
                    cards
                        .filter { it.question.isNotEmpty() && it.answer.isNotEmpty() }
                        .distinctBy { it.answer.lowercase() }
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

    private fun distractors(q: Q): List<String> {
        fun ranked(candidates: List<Q>): List<String> =
            candidates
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
                .map { it.first.answer }

        val others = pool.filter { !it.answer.equals(q.answer, ignoreCase = true) }
        val sameDeck = AnkiPlusLogic.pickDistractors(q.answer, ranked(others.filter { it.parent == q.parent }))
        if (sameDeck.size >= 3) return sameDeck
        return AnkiPlusLogic.pickDistractors(q.answer, ranked(others))
    }

    private fun setInfo(
        text: String,
        color: Int,
    ) {
        resultView.background = null
        resultView.gravity = Gravity.CENTER
        resultView.setPadding(0, dp(16), 0, 0)
        resultView.setTextColor(color)
        resultView.text = text
    }

    /** Rounded Material 3 style container: dark red with soft red text when wrong, dark green with soft green text when right. */
    private fun setFeedback(
        ok: Boolean,
        text: String,
    ) {
        resultView.background =
            GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor((if (ok) "#143829" else "#3B1D22").toColorInt())
            }
        resultView.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        resultView.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        resultView.setPadding(dp(18), dp(14), dp(18), dp(14))
        resultView.setTextColor((if (ok) "#86EFAC" else "#FFB4AB").toColorInt())
        resultView.setTypeface(null, android.graphics.Typeface.BOLD)
        resultView.text = text
    }

    private fun clearFeedback() {
        resultView.background = null
        resultView.text = ""
        resultView.setPadding(0, dp(16), 0, 0)
        resultView.setTypeface(null, android.graphics.Typeface.NORMAL)
        explanationView.visibility = View.GONE
    }

    private fun recordOutcome(
        ok: Boolean,
        picked: Set<Int>,
    ) {
        outcomes[index] = ok
        picks[index] = picked
        if (ok) score++
        if (!retrying) savedId?.let { store.recordAnswer(it, index, ok) }
    }

    private fun isCorrectOption(
        q: Q,
        options: List<String>,
        i: Int,
    ): Boolean = if (q.correctIdx.isNotEmpty()) i in q.correctIdx else options[i] == q.answer

    private fun toggleFlag() {
        if (!flags.add(index)) flags.remove(index)
        updateFlagButton()
    }

    private fun updateFlagButton() {
        flagButton.setText(if (index in flags) R.string.ankiplus_quiz_flagged else R.string.ankiplus_quiz_flag)
    }

    private fun isAnswered(i: Int): Boolean =
        outcomes.containsKey(i) || (!retrying && savedId?.let { id -> i < (store.meta(id)?.answered ?: 0) } == true)

    private fun showNext() {
        nextButton.setText(if (index + 1 >= order.size) R.string.ankiplus_quiz_finish else R.string.ankiplus_quiz_next)
        nextButton.visibility = View.VISIBLE
        scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
    }

    /** Colours the options after an answer, or when going back to a question that was already answered. */
    private fun paintResult(
        q: Q,
        options: List<String>,
        picked: Set<Int>,
    ) {
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val cardFill = androidx.core.content.ContextCompat.getColor(this, R.color.ankiplus_card)
        val multi = q.correctIdx.size > 1
        for (i in 0 until optionsBox.childCount) {
            val v = optionsBox.getChildAt(i) as MaterialButton
            v.isEnabled = false
            val isCorrect = isCorrectOption(q, options, i)
            val isPicked = i in picked
            val missed = multi && isCorrect && !isPicked && picked.isNotEmpty()
            v.text = if (missed) getString(R.string.ankiplus_quiz_missed, options[i]) else options[i]
            when {
                isCorrect && (isPicked || !multi) -> {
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
    }

    private fun showFeedback(
        q: Q,
        ok: Boolean,
    ) {
        setFeedback(ok, if (ok) getString(R.string.ankiplus_quiz_correct) else getString(R.string.ankiplus_quiz_incorrect_header))
        if (q.explanation.isNotBlank()) {
            explanationView.text = q.explanation
            explanationView.visibility = View.VISIBLE
        }
    }

    private fun show() {
        optionsBox.removeAllViews()
        nextButton.visibility = View.GONE
        checkButton.visibility = View.GONE
        prevButton.visibility = View.GONE
        flagButton.visibility = View.GONE
        onCheck = null
        scroller.scrollTo(0, 0)
        clearFeedback()
        progressBar.visibility = View.VISIBLE
        progressBar.setProgressCompat(if (order.isEmpty()) 0 else minOf(index, order.size) * 100 / order.size, true)
        if (index >= order.size) {
            showEnd()
            return
        }
        val q = order[index]
        title.text = getString(R.string.ankiplus_quiz_question_n_of_m, index + 1, order.size)
        questionView.text = q.question
        flagButton.visibility = View.VISIBLE
        updateFlagButton()
        prevButton.visibility = if (index > 0) View.VISIBLE else View.GONE
        if (isAnswered(index)) {
            showReview(q)
            return
        }
        if (q.correctIdx.size > 1) {
            showMulti(q)
            return
        }
        val options = if (q.choices.isNotEmpty()) q.choices else ((distMap[q] ?: emptyList()) + q.answer).shuffled()
        shown[index] = options
        options.forEachIndexed { i, opt ->
            val b = button(opt, false) { }
            b.setOnClickListener {
                val ok = isCorrectOption(q, options, i)
                recordOutcome(ok, setOf(i))
                paintResult(q, options, setOf(i))
                showFeedback(q, ok)
                showNext()
            }
            optionsBox.addView(b)
        }
    }

    /** A question that was answered already: shows the options with their result, nothing can be changed. */
    private fun showReview(q: Q) {
        val options = shown[index] ?: q.choices.ifEmpty { listOf(q.answer) }
        options.forEach { optionsBox.addView(button(it, false) { }) }
        val picked = picks[index].orEmpty()
        paintResult(q, options, picked)
        outcomes[index]?.let { showFeedback(q, it) }
        showNext()
    }

    private fun showMulti(q: Q) {
        val need = q.correctIdx.toSet().size
        val selected = HashSet<Int>()
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val cardFill = androidx.core.content.ContextCompat.getColor(this, R.color.ankiplus_card)
        fun helper() {
            setInfo(getString(R.string.ankiplus_quiz_select_n, need, selected.size), accentText)
            checkButton.isEnabled = selected.size == need
        }
        shown[index] = q.choices
        q.choices.forEachIndexed { i, opt ->
            val b = button(opt, false) { }
            b.setOnClickListener {
                if (i !in selected && selected.size >= need) {
                    // already have all the answers asked for: refuse the extra pick with a small tick
                    b.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    return@setOnClickListener
                }
                if (!selected.add(i)) selected.remove(i)
                val on = i in selected
                b.text = if (on) "\u2713 $opt" else opt
                b.backgroundTintList = ColorStateList.valueOf(if (on) accent else cardFill)
                b.setTextColor(if (on) Color.WHITE else onSurface)
                helper()
            }
            optionsBox.addView(b)
        }
        helper()
        checkButton.visibility = View.VISIBLE
        onCheck = {
            val exact = selected == q.correctIdx.toSet()
            recordOutcome(exact, selected.toSet())
            paintResult(q, q.choices, selected.toSet())
            showFeedback(q, exact)
            checkButton.visibility = View.GONE
            showNext()
        }
    }

    private fun answerText(q: Q): String =
        if (q.correctIdx.isNotEmpty()) q.correctIdx.sorted().joinToString("; ") { q.choices[it] } else q.answer

    private fun showEnd() {
        title.setText(R.string.ankiplus_quiz_finished)
        progressBar.setProgressCompat(100, true)
        questionView.text = getString(R.string.ankiplus_quiz_score, score, order.size)
        val id = savedId
        val wrong =
            if (!retrying && id != null) {
                store.meta(id)?.wrongIndexes.orEmpty()
            } else {
                outcomes.filterValues { !it }.keys.sorted()
            }
        val lines = ArrayList<String>()
        if (wrong.isNotEmpty()) {
            lines.add(getString(R.string.ankiplus_quiz_missed_list))
            wrong.forEach { lines.add("${it + 1}. ${order.getOrNull(it)?.question.orEmpty()}") }
        }
        if (flags.isNotEmpty()) {
            if (lines.isNotEmpty()) lines.add("")
            lines.add(getString(R.string.ankiplus_quiz_flagged_list))
            flags.sorted().forEach { lines.add("${it + 1}. ${order.getOrNull(it)?.question.orEmpty()}") }
        }
        if (lines.isNotEmpty()) {
            setInfo(lines.joinToString("\n"), if (wrong.isNotEmpty()) bad else accentText)
            resultView.gravity = Gravity.START
        }
        val missed = wrong.mapNotNull { order.getOrNull(it) }
        if (missed.isNotEmpty()) {
            optionsBox.addView(button(getString(R.string.ankiplus_quiz_retry_missed), true) { retryMissed(missed) })
            if (imported.isNotEmpty()) {
                optionsBox.addView(
                    button(getString(R.string.ankiplus_quiz_make_cards), false) { b -> confirmMakeCards(missed, b as MaterialButton) },
                )
            }
        }
        optionsBox.addView(
            button(getString(R.string.ankiplus_quiz_play_again), missed.isEmpty()) {
                if (imported.isNotEmpty()) startImported() else start(query)
            },
        )
        optionsBox.addView(button(getString(R.string.ankiplus_quiz_choose_deck_button), false) { chooseDeck() })
        optionsBox.addView(button(getString(R.string.ankiplus_quiz_close), false) { finish() })
    }

    /** Plays only the questions that were missed. Progress saved for the quiz is left alone. */
    private fun retryMissed(missed: List<Q>) {
        order = missed
        index = 0
        score = 0
        picks.clear()
        shown.clear()
        outcomes.clear()
        flags.clear()
        retrying = true
        show()
    }

    private fun confirmMakeCards(
        missed: List<Q>,
        b: MaterialButton,
    ) {
        val quizName = savedId?.let { store.meta(it)?.name }.orEmpty()
        val deckName = getString(R.string.ankiplus_quiz_missed_deck, AnkiPlusLogic.prettyTitle(quizName))
        AlertDialog
            .Builder(this)
            .setMessage(getString(R.string.ankiplus_quiz_make_cards_confirm, missed.size, deckName))
            .setPositiveButton(R.string.ankiplus_quiz_make_cards) { _, _ -> makeCards(missed, deckName, b) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Adds one Basic card per missed question to its own deck. This is the only place the quiz writes to the collection. */
    private fun makeCards(
        missed: List<Q>,
        deckName: String,
        b: MaterialButton,
    ) {
        val rows = missed.map { TextUtils.htmlEncode(it.question) to TextUtils.htmlEncode(answerText(it)) }
        lifecycleScope.launch {
            val added =
                try {
                    withCol {
                        val did = decks.id(deckName)
                        val notetype = notetypes.byName("Basic") ?: notetypes.current()
                        var n = 0
                        rows.forEach { (front, back) ->
                            val note = newNote(notetype)
                            if (note.fields.size >= 2) {
                                note.setField(0, front)
                                note.setField(1, back)
                                addNote(note, did)
                                n++
                            }
                        }
                        n
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    -1
                }
            val message =
                if (added >= 0) {
                    getString(R.string.ankiplus_quiz_make_cards_done, added, deckName)
                } else {
                    getString(R.string.ankiplus_quiz_make_cards_failed)
                }
            if (added >= 0) b.isEnabled = false
            AlertDialog
                .Builder(this@QuizActivity)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    companion object {
        private const val MAX_QUIZ_CHARS = 2_000_000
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
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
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
