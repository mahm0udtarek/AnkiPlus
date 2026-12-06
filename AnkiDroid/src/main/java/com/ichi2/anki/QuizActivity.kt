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
import android.os.CountDownTimer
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
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.text.htmlEncode
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.common.utils.android.showThemedToast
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

    // Fills carry on-primary text, so the tokens supply the matching foreground colour.
    private val accent get() = getColor(R.color.ankiplus_primary_teal)
    private val onAccent get() = getColor(R.color.ankiplus_on_primary_teal)

    // Text drawn on the card follows the light/dark aware stat colours.
    private val accentText get() = getColor(R.color.ankiplus_stat_blue)
    private val ink get() = themeColor(com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
    private lateinit var root: LinearLayout
    private lateinit var title: TextView
    private lateinit var questionView: TextView
    private lateinit var questionCard: MaterialCardView
    private lateinit var questionBox: LinearLayout
    private lateinit var codeView: TextView
    private lateinit var tailView: TextView
    private lateinit var addToDeckButton: MaterialButton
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
    private var examTimer: CountDownTimer? = null
    private var pool: List<Q> = emptyList()
    private var order: List<Q> = emptyList()
    private var loadJob: Job? = null

    /**
     * Owns the session, so it outlives the activity and survives process death.
     * The scalars below read and write it directly, which keeps every call site unchanged.
     */
    private val session: QuizSessionViewModel by viewModels()

    private var retrying: Boolean
        get() = session.state.retrying
        set(value) {
            session.state = session.state.copy(retrying = value)
        }

    private var quizLimit: Int
        get() = session.state.quizLimit
        set(value) {
            session.state = session.state.copy(quizLimit = value)
        }

    private var timedExam: Boolean
        get() = session.state.timedExam
        set(value) {
            session.state = session.state.copy(timedExam = value)
        }

    private var examRemainingMs: Long
        get() = session.state.examRemainingMs
        set(value) {
            session.state = session.state.copy(examRemainingMs = value)
        }

    private var index: Int
        get() = session.state.index
        set(value) {
            session.state = session.state.copy(index = value)
        }

    private var score: Int
        get() = session.state.score
        set(value) {
            session.state = session.state.copy(score = value)
        }

    private var query: String
        get() = session.state.query
        set(value) {
            session.state = session.state.copy(query = value)
        }

    private var savedId: String?
        get() = session.state.savedId
        set(value) {
            session.state = session.state.copy(savedId = value)
        }

    private var distMap: Map<Q, List<String>> = emptyMap()
    private lateinit var ctaButton: MaterialButton
    private lateinit var bar: LinearLayout
    private lateinit var statusView: TextView
    private val optionRows = ArrayList<OptionRow>()
    private lateinit var scroller: ScrollView
    private var imported: List<Q> = emptyList()
    private val store by lazy { QuizStore(java.io.File(filesDir, "quizzes")) }
    private val pickFile =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importFrom(uri)
        }
    private val aiGenerate =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { chooseDeck() }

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
                .getColor(this, R.color.ankiplus_surface_level_1)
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
        codeView =
            TextView(this).apply {
                typeface = android.graphics.Typeface.MONOSPACE
                textSize = 14f
                setTextColor(onSurface)
                textDirection = View.TEXT_DIRECTION_LTR
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                gravity = Gravity.START
                setTextIsSelectable(true)
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(8).toFloat()
                        setColor(getColor(R.color.ankiplus_code_bg))
                    }
                setPadding(dp(14), dp(12), dp(14), dp(12))
                visibility = View.GONE
                layoutParams =
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(16)
                        marginEnd = dp(16)
                    }
            }
        tailView =
            TextView(this).apply {
                textSize = 20f
                setTextColor(onSurface)
                gravity = Gravity.CENTER
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                setPadding(dp(20), dp(16), dp(20), dp(28))
                visibility = View.GONE
            }
        questionBox =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(questionView)
                addView(codeView)
                addView(tailView)
            }
        questionCard =
            MaterialCardView(this).apply {
                radius = dp(28).toFloat()
                cardElevation = dp(6).toFloat()
                setCardBackgroundColor(surface)
                addView(questionBox)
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
        addToDeckButton =
            button(getString(R.string.ankiplus_quiz_add_to_deck), false) { }.apply {
                visibility = View.GONE
                minHeight = dp(40)
                textSize = 14f
                strokeWidth = 0
                backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                setTextColor(accentText)
                (layoutParams as LinearLayout.LayoutParams).apply {
                    width = LinearLayout.LayoutParams.WRAP_CONTENT
                    bottomMargin = 0
                    topMargin = dp(4)
                }
            }
        explanationView =
            TextView(this).apply {
                textSize = 15f
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                setTextColor(onSurface)
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(getColor(R.color.ankiplus_surface_level_2))
                        setStroke(dp(1), getColor(R.color.ankiplus_card_stroke))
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
                trackThickness = dp(3)
                trackCornerRadius = dp(2)
                setIndicatorColor(getColor(R.color.ankiplus_primary_teal))
                setTrackColor(getColor(R.color.ankiplus_progress_track))
                visibility = View.GONE
                layoutParams =
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    }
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
                minHeight = dp(44)
                textSize = 14f
                cornerRadius = dp(22)
                minWidth = 0
                (layoutParams as LinearLayout.LayoutParams).apply {
                    width = LinearLayout.LayoutParams.WRAP_CONTENT
                    bottomMargin = 0
                    rightMargin = dp(8)
                }
            }
        ctaButton =
            button(getString(R.string.ankiplus_quiz_check), true) { }.apply {
                minHeight = dp(44)
                textSize = 15f
                cornerRadius = dp(22)
                minWidth = dp(112)
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                (layoutParams as LinearLayout.LayoutParams).apply {
                    width = LinearLayout.LayoutParams.WRAP_CONTENT
                    bottomMargin = 0
                }
            }
        statusView =
            TextView(this).apply {
                textSize = 13f
                gravity = Gravity.CENTER
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setTextColor(onSurface)
                alpha = 0.75f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), 0, dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        bar =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setBackgroundResource(R.drawable.ankiplus_quiz_bar)
                addView(prevButton)
                addView(statusView)
                addView(ctaButton)
                visibility = View.GONE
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
                setPadding(dp(20), dp(16), dp(20), dp(20))
                addView(titleRow)
                addView(progressBar)
                addView(questionCard)
                addView(optionsBox)
                addView(resultView)
                addView(addToDeckButton)
                addView(explanationView)
            }
        scroller =
            ScrollView(this).apply {
                setBackgroundColor(getColor(R.color.ankiplus_bg))
                addView(root)
            }
        val frame =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(getColor(R.color.ankiplus_bg))
                addView(scroller, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
        enableEdgeToEdge()
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = sys.top)
            bar.updatePadding(bottom = dp(10) + sys.bottom)
            insets
        }
        setContentView(frame)
        if (session.restored) {
            // A session was running when this activity was last destroyed: put it back as it was.
            restoreSession()
            return
        }
        val uri = intent?.data
        val deckName = intent?.getStringExtra(EXTRA_DECK_NAME)
        if (uri != null) {
            importFrom(uri)
        } else if (deckName != null) {
            start("deck:\"${AnkiPlusLogic.escapeQuery(deckName)}\"")
        } else {
            chooseDeck()
        }
    }

    private fun chooseDeck() {
        cancelExamTimer()
        clearQuestionExtras()
        title.setText(R.string.ankiplus_quiz)
        questionView.setText(R.string.ankiplus_quiz_choose_deck)
        // The deck list below is the choice: no oversized prompt card on the hub
        questionCard.visibility = View.GONE
        resultView.text = ""
        bar.visibility = View.GONE
        optionsBox.removeAllViews()
        lifecycleScope.launch {
            val decks =
                withCol {
                    decks.allNamesAndIds(skipEmptyDefault = true, includeFiltered = false).map {
                        it to decks.cardCount(it.id, includeSubdecks = true)
                    }
                }
            optionsBox.removeAllViews()
            optionsBox.addView(button(getString(R.string.ankiplus_quiz_all_decks), true) { start("") })
            optionsBox.addView(
                button(getString(R.string.ankiplus_ai_generate), true) {
                    aiGenerate.launch(android.content.Intent(this@QuizActivity, com.ichi2.anki.aigen.AiGeneratorActivity::class.java))
                },
            )
            optionsBox.addView(button(getString(R.string.ankiplus_quiz_import), false) { pickFile.launch(arrayOf("*/*")) })
            addSavedQuizzes()
            if (decks.isNotEmpty()) {
                optionsBox.addView(sectionHeader(getString(R.string.ankiplus_quiz_study_from_deck)))
            }
            decks.forEach { (d, count) ->
                val label = AnkiPlusLogic.deckTrail(d.name)
                val deckQuery = "deck:\"${AnkiPlusLogic.escapeQuery(d.name)}\""
                optionsBox.addView(deckRow(label, count) { showSetupSheet(label, deckQuery, count) })
            }
        }
    }

    /** A deck entry with its card count as a trailing pill. */
    private fun deckRow(
        label: String,
        count: Int,
        onClick: () -> Unit,
    ): View {
        val labelView =
            TextView(this).apply {
                text = label
                textSize = 16f
                setTextColor(ink)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        val pill =
            TextView(this).apply {
                text = getString(R.string.ankiplus_quiz_cards_pill, count)
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ink)
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(getColor(R.color.ankiplus_pill_neutral))
                    }
                setPadding(dp(10), dp(4), dp(10), dp(4))
                layoutParams =
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(12)
                    }
            }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(18), dp(8), dp(14), dp(8))
            background =
                GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(getColor(R.color.ankiplus_surface_level_1))
                    setStroke(dp(1), getColor(R.color.ankiplus_card_stroke))
                }
            isClickable = true
            isFocusable = true
            contentDescription = "$label, ${pill.text}"
            setOnClickListener { onClick() }
            addView(labelView)
            addView(pill)
            layoutParams =
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
        }
    }

    private fun choiceChip(
        text: String,
        selected: Boolean,
        onClick: () -> Unit,
    ): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 14f
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            paintChip(this, selected)
            layoutParams =
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
        }

    private fun paintChip(
        chip: TextView,
        selected: Boolean,
    ) {
        chip.background =
            GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(if (selected) accent else getColor(R.color.ankiplus_surface_level_2))
                setStroke(dp(1), if (selected) accent else getColor(R.color.ankiplus_card_stroke))
            }
        chip.setTextColor(if (selected) onAccent else ink)
        chip.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
    }

    /** Material 3 modal bottom sheet: how many questions, practice or timed exam, then start. */
    private fun showSetupSheet(
        label: String,
        deckQuery: String,
        cardCount: Int,
    ) {
        val dialog = BottomSheetDialog(this)
        var limit = 10
        var timed = false
        val counts = listOf(10, 20, 50, Int.MAX_VALUE)

        fun sectionLabel(text: String) =
            TextView(this).apply {
                this.text = text
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(accentText)
                setPadding(0, dp(18), 0, dp(8))
            }

        fun chipRow(
            labels: List<String>,
            initial: Int,
            onPick: (Int) -> Unit,
        ): LinearLayout {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val chips = ArrayList<TextView>()
            labels.forEachIndexed { i, text ->
                chips.add(
                    choiceChip(text, i == initial) {
                        onPick(i)
                        chips.forEachIndexed { j, c -> paintChip(c, j == i) }
                    },
                )
            }
            chips.forEach { row.addView(it) }
            return row
        }
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(20), dp(24), dp(28))
                background =
                    GradientDrawable().apply {
                        val r = dp(28).toFloat()
                        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                        setColor(getColor(R.color.ankiplus_surface_level_1))
                    }
                addView(
                    TextView(this@QuizActivity).apply {
                        text = getString(R.string.ankiplus_quiz_setup_title)
                        textSize = 20f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(ink)
                        ViewCompat.setAccessibilityHeading(this, true)
                    },
                )
                addView(
                    TextView(this@QuizActivity).apply {
                        text = "$label \u00B7 ${getString(R.string.ankiplus_quiz_cards_pill, cardCount)}"
                        textSize = 14f
                        alpha = 0.75f
                        setTextColor(ink)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.MIDDLE
                        textDirection = View.TEXT_DIRECTION_ANY_RTL
                        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    },
                )
                addView(sectionLabel(getString(R.string.ankiplus_quiz_setup_count)))
                addView(
                    chipRow(
                        counts.map { if (it == Int.MAX_VALUE) getString(R.string.ankiplus_quiz_setup_all) else it.toString() },
                        0,
                    ) { limit = counts[it] },
                )
                addView(sectionLabel(getString(R.string.ankiplus_quiz_setup_mode)))
                addView(
                    chipRow(
                        listOf(getString(R.string.ankiplus_quiz_mode_practice), getString(R.string.ankiplus_quiz_mode_timed)),
                        0,
                    ) { timed = it == 1 },
                )
                addView(
                    button(getString(R.string.ankiplus_quiz_setup_start), true) {
                        dialog.dismiss()
                        start(deckQuery, limit, timed)
                    }.apply {
                        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(24)
                        (layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
                    },
                )
            }
        dialog.setContentView(content)
        (content.parent as? View)?.setBackgroundColor(Color.TRANSPARENT)
        dialog.show()
    }

    private fun clearQuestionExtras() {
        codeView.visibility = View.GONE
        tailView.visibility = View.GONE
        questionView.visibility = View.VISIBLE
        questionView.setPadding(dp(20), dp(36), dp(20), dp(36))
    }

    /** Shows a question. CLI blocks go in a monospace container with the trailing question kept below it. */
    private fun setQuestion(text: String) {
        val split = AnkiPlusLogic.splitCli(text)
        if (split == null) {
            questionView.text = text
            clearQuestionExtras()
            return
        }
        questionView.text = split.before
        questionView.visibility = if (split.before.isBlank()) View.GONE else View.VISIBLE
        questionView.setPadding(dp(20), dp(28), dp(20), dp(14))
        codeView.text = split.code
        codeView.visibility = View.VISIBLE
        tailView.text = split.after
        tailView.visibility = if (split.after.isBlank()) View.GONE else View.VISIBLE
        if (split.after.isBlank()) codeView.setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun cancelExamTimer() {
        examTimer?.cancel()
        examTimer = null
    }

    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(total / 60, total % 60)
    }

    private fun questionTitle(): String {
        val base = getString(R.string.ankiplus_quiz_question_n_of_m, index + 1, order.size)
        return if (timedExam) "$base \u00B7 ${clock(examRemainingMs)}" else base
    }

    private fun startExamTimer(remaining: Long = -1L) {
        cancelExamTimer()
        examRemainingMs = if (remaining > 0L) remaining else order.size * EXAM_SECONDS_PER_QUESTION * 1000L
        examTimer =
            object : CountDownTimer(examRemainingMs, 1000L) {
                override fun onTick(millisUntilFinished: Long) {
                    examRemainingMs = millisUntilFinished
                    if (index < order.size) title.text = questionTitle()
                }

                override fun onFinish() {
                    examTimer = null
                    if (isFinishing || isDestroyed) return
                    showThemedToast(this@QuizActivity, R.string.ankiplus_quiz_time_up, true)
                    index = order.size
                    show()
                }
            }.start()
    }

    override fun onPause() {
        // The exam clock stops the moment the app leaves the screen: backgrounding or locking
        // the phone must never burn exam time.
        pauseExamTimer()
        persistSession()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        resumeExamTimer()
    }

    private fun pauseExamTimer() {
        if (examTimer == null) return
        examTimer?.cancel()
        examTimer = null
    }

    private fun resumeExamTimer() {
        if (!timedExam || examTimer != null || examRemainingMs <= 0L || index >= order.size) return
        startExamTimer(examRemainingMs)
    }

    override fun onDestroy() {
        cancelExamTimer()
        super.onDestroy()
    }

    private fun addSavedQuizzes() {
        val saved = store.list()
        if (saved.isEmpty()) return
        optionsBox.addView(sectionHeader(getString(R.string.ankiplus_quiz_saved)))
        saved.forEach { m -> optionsBox.addView(savedCard(m)) }
    }

    private fun sectionHeader(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(accentText)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(8))
            androidx.core.view.ViewCompat
                .setAccessibilityHeading(this, true)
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
        val statusLine =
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
                trackThickness = dp(4)
                trackCornerRadius = dp(2)
                setIndicatorColor(accent)
                setTrackColor(getColor(R.color.ankiplus_progress_track))
                progress = if (m.total <= 0) 0 else m.answered * 100 / m.total
            }
        val left =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(titleView)
                addView(statusLine)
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
                    setTextColor(getColor(if (strong) R.color.ankiplus_success_text else R.color.ankiplus_error_text))
                    background =
                        GradientDrawable().apply {
                            cornerRadius = dp(12).toFloat()
                            setColor(getColor(if (strong) R.color.ankiplus_success_fill else R.color.ankiplus_error_fill))
                        }
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    layoutParams =
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(10)
                        }
                },
            )
        }
        val missedCount = m.wrongIndexes.size
        val flaggedCount = m.flagged.size
        if (missedCount > 0 || flaggedCount > 0) {
            val chips =
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams =
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(10)
                        }
                }

            fun quickChip(
                text: String,
                indexes: List<Int>,
            ) = TextView(this).apply {
                this.text = text
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(accentText)
                gravity = Gravity.CENTER
                minimumHeight = dp(36)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(getColor(R.color.ankiplus_surface_level_2))
                        setStroke(dp(1), getColor(R.color.ankiplus_card_stroke))
                    }
                isClickable = true
                isFocusable = true
                setOnClickListener { openSavedSubset(m.id, indexes) }
                layoutParams =
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(8)
                    }
            }
            if (missedCount > 0) {
                chips.addView(quickChip(getString(R.string.ankiplus_quiz_chip_retry_missed, missedCount), m.wrongIndexes))
            }
            if (flaggedCount > 0) {
                chips.addView(quickChip(getString(R.string.ankiplus_quiz_chip_review_flagged, flaggedCount), m.flagged.sorted()))
            }
            left.addView(chips)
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
                    val popup = PopupMenu(this@QuizActivity, v)
                    popup.apply {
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
                    }
                    popup.show()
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
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = getColor(R.color.ankiplus_card_stroke)
            setCardBackgroundColor(getColor(R.color.ankiplus_surface_level_1))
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

    /** Plays only some questions of a saved quiz (missed or flagged). Saved progress is left alone. */
    private fun openSavedSubset(
        id: String,
        indexes: List<Int>,
    ) {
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
        val subset = indexes.mapNotNull { items.getOrNull(it) }
        if (subset.isEmpty()) return
        savedId = id
        imported = items
        order = subset
        index = 0
        score = 0
        resetSession()
        retrying = true
        show()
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
        flags.addAll(store.meta(id)?.flagged.orEmpty())
        show()
    }

    /** Puts back a session that outlived the activity: same questions, same options, same place. */
    private fun restoreSession() {
        val state = session.state
        order = state.questions.map { it.toQ() }
        picks.clear()
        picks.putAll(state.picks)
        shown.clear()
        shown.putAll(state.shown)
        outcomes.clear()
        outcomes.putAll(state.outcomes)
        flags.clear()
        flags.addAll(state.flags)
        imported = emptyList()
        distMap = emptyMap()
        show()
        resumeExamTimer()
    }

    /** Stores the session so a resize, a rotation or process death cannot lose it. */
    private fun persistSession() {
        session.state =
            session.state.copy(
                questions = order.map { it.toSessionQuestion() },
                picks = HashMap(picks),
                shown = HashMap(shown),
                outcomes = HashMap(outcomes),
                flags = HashSet(flags),
            )
        session.save()
    }

    private fun Q.toSessionQuestion(): QuizQuestion =
        QuizQuestion(question, answer, did, parent, tags, qw, choices, correctIdx, explanation)

    private fun QuizQuestion.toQ(): Q = Q(question, answer, did, parent, tags, qw, choices, correctIdx, explanation)

    private fun resetSession() {
        picks.clear()
        shown.clear()
        outcomes.clear()
        flags.clear()
        retrying = false
        cancelExamTimer()
        clearQuestionExtras()
        bar.visibility = View.GONE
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
                    clearQuestionExtras()
                    title.setText(R.string.ankiplus_quiz)
                    questionView.setText(R.string.ankiplus_quiz_import_failed)
                    resultView.text = result.message
                    resultView.setTextColor(getColor(R.color.ankiplus_error_text))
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
        savedId?.let { id -> flags.addAll(store.meta(id)?.flagged.orEmpty()) }
        show()
    }

    private fun start(
        deckQuery: String,
        limit: Int = 10,
        timed: Boolean = false,
    ) {
        quizLimit = limit
        timedExam = timed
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
                        val cap = if (quizLimit >= 1000) 2000 else maxOf(300, quizLimit * 3)
                        val ids = findCards(query).shuffled().take(cap)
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
                                }.take(quizLimit)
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
                if (timedExam) startExamTimer()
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
                cornerRadius = dp(14).toFloat()
                setColor(getColor(if (ok) R.color.ankiplus_success_fill else R.color.ankiplus_error_fill))
                setStroke(dp(1), getColor(if (ok) R.color.ankiplus_success else R.color.ankiplus_error))
            }
        resultView.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        resultView.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        resultView.setPadding(dp(18), dp(14), dp(18), dp(14))
        resultView.setTextColor(getColor(if (ok) R.color.ankiplus_success_text else R.color.ankiplus_error_text))
        resultView.setTypeface(null, android.graphics.Typeface.BOLD)
        resultView.text = text
    }

    private fun clearFeedback() {
        resultView.background = null
        resultView.text = ""
        resultView.setPadding(0, dp(16), 0, 0)
        resultView.setTypeface(null, android.graphics.Typeface.NORMAL)
        explanationView.visibility = View.GONE
        addToDeckButton.visibility = View.GONE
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
        if (!retrying) savedId?.let { store.setFlags(it, flags) }
        if (isAnswered(index)) statusView.text = statsText()
        updateFlagButton()
        persistSession()
    }

    private fun updateFlagButton() {
        flagButton.setText(if (index in flags) R.string.ankiplus_quiz_flagged else R.string.ankiplus_quiz_flag)
    }

    private fun isAnswered(i: Int): Boolean =
        outcomes.containsKey(i) || (!retrying && savedId?.let { id -> i < (store.meta(id)?.answered ?: 0) } == true)

    /** Live session stats for the bar once an answer is checked: the banner above already says right or wrong. */
    private fun statsText(): String {
        val id = savedId
        val answered = if (!retrying && id != null) store.meta(id)?.answered ?: outcomes.size else outcomes.size
        val pct = AnkiPlusLogic.accuracyPercent(score, answered)
        val scoreText = getString(R.string.ankiplus_quiz_stats_score, score, answered, pct)
        return if (flags.isEmpty()) scoreText else "$scoreText \u00B7 ${getString(R.string.ankiplus_quiz_stats_flagged, flags.size)}"
    }

    private fun showNext() {
        statusView.text = statsText()
        ctaButton.setText(if (index + 1 >= order.size) R.string.ankiplus_quiz_finish else R.string.ankiplus_quiz_next)
        ctaButton.isEnabled = true
        ctaButton.alpha = 1f
        ctaButton.setOnClickListener {
            index++
            show()
        }
        scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
    }

    /** Fills the main action. A disabled action stays visible at 38% alpha until the answer is ready to check. */
    private fun setCta(
        text: Int,
        enabled: Boolean,
        onClick: () -> Unit,
    ) {
        ctaButton.setText(text)
        ctaButton.isEnabled = enabled
        ctaButton.alpha = if (enabled) 1f else 0.38f
        ctaButton.setOnClickListener { if (ctaButton.isEnabled) onClick() }
    }

    /**
     * One answer option: a leading letter badge for single answers, a checkbox badge for multiple answers,
     * with the selected, correct, wrong and missed states drawn from the design tokens.
     */
    private inner class OptionRow(
        private val letter: String?,
    ) : LinearLayout(this@QuizActivity) {
        private val badge = TextView(this@QuizActivity)
        val label = TextView(this@QuizActivity)

        init {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams =
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            badge.apply {
                textSize = 13f
                gravity = Gravity.CENTER
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
            }
            label.apply {
                textSize = 16f
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setPadding(dp(12), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            addView(badge)
            addView(label)
            idle()
        }

        private fun paint(
            fill: Int,
            stroke: Int,
            strokeWidth: Int,
            labelColor: Int,
            badgeFill: Int,
            badgeStroke: Int,
            badgeText: String,
            badgeTextColor: Int,
        ) {
            background =
                GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(fill)
                    setStroke(strokeWidth, stroke)
                }
            label.setTextColor(labelColor)
            badge.background =
                GradientDrawable().apply {
                    cornerRadius = dp(if (letter == null) 6 else 13).toFloat()
                    setColor(badgeFill)
                    setStroke(dp(1), badgeStroke)
                }
            badge.text = badgeText
            badge.setTextColor(badgeTextColor)
            alpha = 1f
        }

        fun idle() {
            paint(
                fill = getColor(R.color.ankiplus_surface_level_1),
                stroke = getColor(R.color.ankiplus_card_stroke),
                strokeWidth = dp(1),
                labelColor = ink,
                badgeFill = Color.TRANSPARENT,
                badgeStroke = getColor(R.color.ankiplus_card_stroke),
                badgeText = letter.orEmpty(),
                badgeTextColor = ink,
            )
        }

        fun selected() {
            val teal = getColor(R.color.ankiplus_primary_teal)
            paint(
                fill = getColor(R.color.ankiplus_selected_fill),
                stroke = teal,
                strokeWidth = dp(2),
                labelColor = ink,
                badgeFill = teal,
                badgeStroke = teal,
                badgeText = letter ?: "\u2713",
                badgeTextColor = onAccent,
            )
        }

        fun correct(missed: Boolean) {
            val ok = getColor(R.color.ankiplus_success)
            paint(
                fill = getColor(R.color.ankiplus_success_fill),
                stroke = ok,
                strokeWidth = dp(if (missed) 2 else 1),
                labelColor = getColor(R.color.ankiplus_success_text),
                badgeFill = ok,
                badgeStroke = ok,
                badgeText = "\u2713",
                badgeTextColor = getColor(R.color.ankiplus_success_fill),
            )
        }

        fun wrong() {
            val err = getColor(R.color.ankiplus_error)
            paint(
                fill = getColor(R.color.ankiplus_error_fill),
                stroke = err,
                strokeWidth = dp(1),
                labelColor = getColor(R.color.ankiplus_error_text),
                badgeFill = err,
                badgeStroke = err,
                badgeText = "\u2715",
                badgeTextColor = getColor(R.color.ankiplus_error_fill),
            )
        }

        fun dimmed() {
            idle()
            alpha = 0.5f
        }
    }

    private fun optionRow(
        text: String,
        letter: String?,
        onClick: () -> Unit,
    ): OptionRow {
        val row = OptionRow(letter)
        row.label.text = text
        row.isClickable = true
        row.isFocusable = true
        row.setOnClickListener { onClick() }
        return row
    }

    /** Rebuilds the option list: letters for a single answer, checkboxes when several answers are needed. */
    private fun addRows(
        options: List<String>,
        checkboxes: Boolean,
    ) {
        optionsBox.removeAllViews()
        optionRows.clear()
        options.forEachIndexed { i, opt ->
            val letter = if (checkboxes) null else ('A' + i).toString()
            val row = optionRow(opt, letter) { }
            optionRows.add(row)
            optionsBox.addView(row)
        }
    }

    /** Colours the options after an answer, or when going back to a question that was already answered. */
    private fun paintResult(
        q: Q,
        options: List<String>,
        picked: Set<Int>,
    ) {
        val multi = q.correctIdx.size > 1
        optionRows.forEachIndexed { i, row ->
            row.isClickable = false
            val text = options.getOrElse(i) { "" }
            row.label.text = text
            val isCorrect = isCorrectOption(q, options, i)
            val isPicked = i in picked
            when {
                isCorrect && (isPicked || !multi) -> row.correct(missed = false)
                isPicked -> row.wrong()
                isCorrect -> {
                    row.label.text = getString(R.string.ankiplus_quiz_missed, text)
                    row.correct(missed = true)
                }
                else -> row.dimmed()
            }
        }
    }

    private fun showFeedback(
        q: Q,
        ok: Boolean,
    ) {
        if (q.explanation.isNotBlank()) {
            // The explanation card says what happened; the bar only keeps the CTA
            clearFeedback()
            explanationView.text = q.explanation
            explanationView.visibility = View.VISIBLE
        } else {
            // No explanation: the result shows once, in the bar
            explanationView.visibility = View.GONE
            setFeedback(
                ok,
                if (ok) getString(R.string.ankiplus_quiz_correct) else getString(R.string.ankiplus_quiz_incorrect_header),
            )
        }
        updateAddToDeck(q, ok)
    }

    /** A missed question from an imported quiz can be saved to the collection as a Basic note. */
    private fun updateAddToDeck(
        q: Q,
        ok: Boolean,
    ) {
        if (ok || imported.isEmpty()) {
            addToDeckButton.visibility = View.GONE
            return
        }
        addToDeckButton.visibility = View.VISIBLE
        addToDeckButton.isEnabled = true
        addToDeckButton.alpha = 1f
        addToDeckButton.setOnClickListener { pickDeckAndAdd(q) }
    }

    private fun pickDeckAndAdd(q: Q) {
        lifecycleScope.launch {
            val names = withCol { decks.allNamesAndIds(skipEmptyDefault = false, includeFiltered = false) }
            AlertDialog
                .Builder(this@QuizActivity)
                .setTitle(R.string.ankiplus_quiz_add_to_deck_title)
                .setItems(names.map { AnkiPlusLogic.deckTrail(it.name) }.toTypedArray()) { _, which ->
                    val target = names[which]
                    addOneCard(q, target.id, target.name)
                }.setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /** Adds the question and its correct answer as a Basic note. This and [makeCards] are the only writes to the collection. */
    private fun addOneCard(
        q: Q,
        deckId: Long,
        deckName: String,
    ) {
        val front = q.question.htmlEncode()
        val back = answerText(q).htmlEncode()
        lifecycleScope.launch {
            val added =
                try {
                    withCol {
                        val notetype = notetypes.byName("Basic") ?: notetypes.current()
                        val note = newNote(notetype)
                        if (note.fields.size >= 2) {
                            note.setField(0, front)
                            note.setField(1, back)
                            addNote(note, deckId)
                            true
                        } else {
                            false
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
            if (added) {
                addToDeckButton.isEnabled = false
                addToDeckButton.alpha = 0.5f
                showThemedToast(this@QuizActivity, getString(R.string.ankiplus_quiz_add_to_deck_done, deckName), true)
            } else {
                showThemedToast(this@QuizActivity, R.string.ankiplus_quiz_add_to_deck_failed, true)
            }
        }
    }

    private fun show() {
        showInternal()
        persistSession()
    }

    private fun showInternal() {
        optionsBox.removeAllViews()
        optionRows.clear()
        flagButton.visibility = View.GONE
        bar.visibility = View.GONE
        scroller.scrollTo(0, 0)
        questionCard.visibility = View.VISIBLE
        clearFeedback()
        progressBar.visibility = View.VISIBLE
        progressBar.setProgressCompat(if (order.isEmpty()) 0 else minOf(index, order.size) * 100 / order.size, true)
        if (index >= order.size) {
            showEnd()
            return
        }
        val q = order[index]
        title.text = questionTitle()
        setQuestion(q.question)
        flagButton.visibility = View.VISIBLE
        updateFlagButton()
        prevButton.isEnabled = index > 0
        prevButton.alpha = if (index > 0) 1f else 0.38f
        if (isAnswered(index)) {
            showReview(q)
            return
        }
        if (q.correctIdx.size > 1) {
            showMulti(q)
            return
        }
        // Reuse the options already drawn for this question: a redraw must not reshuffle them.
        val options =
            shown[index]
                ?: if (q.choices.isNotEmpty()) q.choices else ((distMap[q] ?: emptyList()) + q.answer).shuffled()
        shown[index] = options
        addRows(options, checkboxes = false)
        bar.visibility = View.VISIBLE
        statusView.setText(R.string.ankiplus_quiz_select_one)
        setCta(R.string.ankiplus_quiz_check, false) { }
        var picked = -1
        optionRows.forEachIndexed { i, row ->
            row.setOnClickListener {
                if (picked == i) return@setOnClickListener
                picked = i
                optionRows.forEachIndexed { j, other -> if (j == i) other.selected() else other.idle() }
                statusView.setText(R.string.ankiplus_quiz_ready_check)
                setCta(R.string.ankiplus_quiz_check, true) {
                    val ok = isCorrectOption(q, options, i)
                    recordOutcome(ok, setOf(i))
                    paintResult(q, options, setOf(i))
                    showFeedback(q, ok)
                    showNext()
                }
            }
        }
    }

    /** A question that was answered already: shows the options with their result, nothing can be changed. */
    private fun showReview(q: Q) {
        val options = shown[index] ?: q.choices.ifEmpty { listOf(q.answer) }
        addRows(options, checkboxes = q.correctIdx.size > 1)
        paintResult(q, options, picks[index].orEmpty())
        val outcome =
            outcomes[index] ?: run {
                val id = savedId
                if (retrying || id == null) {
                    null
                } else {
                    store
                        .meta(id)
                        ?.results
                        ?.getOrNull(index)
                        ?.let { it == '1' }
                }
            }
        outcome?.let { showFeedback(q, it) }
        bar.visibility = View.VISIBLE
        showNext()
    }

    private fun showMulti(q: Q) {
        val need = q.correctIdx.toSet().size
        val selected = HashSet<Int>()
        shown[index] = q.choices
        addRows(q.choices, checkboxes = true)

        fun helper() {
            val ready = selected.size == need
            statusView.text = getString(R.string.ankiplus_quiz_select_n, need, selected.size)
            ctaButton.isEnabled = ready
            ctaButton.alpha = if (ready) 1f else 0.38f
        }
        optionRows.forEachIndexed { i, row ->
            row.setOnClickListener {
                if (i !in selected && selected.size >= need) {
                    // already have all the answers asked for: refuse the extra pick with a small tick
                    row.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    return@setOnClickListener
                }
                if (!selected.add(i)) selected.remove(i)
                if (i in selected) row.selected() else row.idle()
                helper()
            }
        }
        bar.visibility = View.VISIBLE
        ctaButton.setText(R.string.ankiplus_quiz_check)
        ctaButton.setOnClickListener {
            if (selected.size != need) return@setOnClickListener
            val exact = selected == q.correctIdx.toSet()
            recordOutcome(exact, selected.toSet())
            paintResult(q, q.choices, selected.toSet())
            showFeedback(q, exact)
            showNext()
        }
        helper()
    }

    private fun answerText(q: Q): String =
        if (q.correctIdx.isNotEmpty()) q.correctIdx.sorted().joinToString("; ") { q.choices[it] } else q.answer

    private fun showEnd() {
        cancelExamTimer()
        bar.visibility = View.GONE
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
            setInfo(lines.joinToString("\n"), getColor(if (wrong.isNotEmpty()) R.color.ankiplus_error_text else R.color.ankiplus_stat_blue))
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
                if (imported.isNotEmpty()) startImported() else start(query, quizLimit, timedExam)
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
        val rows = missed.map { it.question.htmlEncode() to answerText(it).htmlEncode() }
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
        /** Full deck name: when present the quiz starts straight away for that deck. */
        const val EXTRA_DECK_NAME = "ankiplus_deck_name"
        private const val MAX_QUIZ_CHARS = 2_000_000

        /** Timed exam: total time is this many seconds for every question in the quiz. */
        private const val EXAM_SECONDS_PER_QUESTION = 45
    }

    private fun button(
        text: String,
        filled: Boolean,
        singleLine: Boolean = false,
        onClick: (View) -> Unit,
    ): MaterialButton {
        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        return MaterialButton(this).apply {
            this.text = text
            isAllCaps = false
            if (singleLine) {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            textSize = 16f
            cornerRadius = dp(18)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(56)
            if (filled) {
                backgroundTintList = ColorStateList.valueOf(accent)
                setTextColor(onAccent)
            } else {
                backgroundTintList = ColorStateList.valueOf(getColor(R.color.ankiplus_surface_level_1))
                setTextColor(onSurface)
                strokeColor = ColorStateList.valueOf(getColor(R.color.ankiplus_card_stroke))
                strokeWidth = dp(1)
            }
            layoutParams =
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            setOnClickListener { onClick(it) }
        }
    }
}
