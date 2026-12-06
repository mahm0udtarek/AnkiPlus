// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Generate from PDF / Notes: pick a file, choose what to make, watch progress, review and edit the result,
// then save it as a Saved quiz or as Anki cards. Nothing is saved until the user taps the save button.
package com.ichi2.anki.aigen

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.text.htmlEncode
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.QuizImport
import com.ichi2.anki.QuizStore
import com.ichi2.anki.common.utils.android.showThemedToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AiGeneratorActivity : AppCompatActivity() {
    private enum class Phase { START, PROGRESS, PREVIEW }

    private val settings by lazy { AiSettings(this) }
    private val extractor by lazy { DocumentExtractor(this) }
    private lateinit var content: FrameLayout
    private var phase = Phase.START
    private var uri: Uri? = null
    private var info: DocInfo? = null
    private var options: GenOptions? = null
    private var job: Job? = null
    private var progress: TextView? = null
    private var sheet: BottomSheetDialog? = null

    private val questions = ArrayList<QuestionDraft>()
    private val cards = ArrayList<CardDraft>()
    private val checked = ArrayList<Boolean>()
    private var quizName = ""
    private var deckName = ""

    private val pick =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
            if (picked == null) {
                if (info == null) finish()
            } else {
                open(picked)
            }
        }

    private fun dp(v: Int) = AiUi.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        title = "Generate from PDF / Notes"
        content = FrameLayout(this)
        content.setBackgroundColor(AiUi.BG)
        AiUi.insets(content)
        setContentView(content)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = goBack()
            },
        )
        if (savedInstanceState == null) {
            if (settings.isReady()) choose() else showSetup()
        }
    }

    override fun onResume() {
        super.onResume()
        if (phase == Phase.START && info == null && uri == null && settings.isReady() && job == null && sheet == null) {
            // Back from the settings screen with a working provider: continue.
            showStart()
        }
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }

    private fun goBack() {
        when (phase) {
            Phase.PROGRESS -> cancelRun()
            Phase.PREVIEW ->
                AlertDialog
                    .Builder(this)
                    .setMessage("Discard the generated items?")
                    .setPositiveButton("Discard") { _, _ -> finish() }
                    .setNegativeButton("Keep editing", null)
                    .show()
            Phase.START -> finish()
        }
    }

    private fun choose() {
        pick.launch(arrayOf("application/pdf", "text/markdown", "text/plain", "text/x-markdown", "application/octet-stream"))
    }

    private fun show(view: View) {
        content.removeAllViews()
        content.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun page(): LinearLayout =
        AiUi.column(this).apply {
            setPadding(dp(20), dp(24), dp(20), dp(24))
            gravity = android.view.Gravity.CENTER_HORIZONTAL
        }

    private fun showSetup() {
        phase = Phase.START
        val col = page()
        col.addView(AiUi.label(this, "Set up an AI provider first", 20f, AiUi.TEXT, true))
        col.addView(
            AiUi.label(this, "Add a Gemini key, an OpenAI-compatible key, or a local server. It takes a minute.").apply {
                setPadding(0, dp(8), 0, dp(16))
            },
        )
        col.addView(AiUi.button(this, "Open AI settings", true) { startActivity(Intent(this, AiSettingsActivity::class.java)) })
        col.addView(AiUi.button(this, "Close", false) { finish() })
        show(col)
    }

    private fun showStart(message: String? = null) {
        phase = Phase.START
        val col = page()
        col.addView(AiUi.label(this, "Generate from PDF / Notes", 22f, AiUi.TEXT, true))
        val doc = info
        col.addView(
            AiUi
                .label(
                    this,
                    if (doc !=
                        null
                    ) {
                        "${doc.name}${if (doc.isPdf) " (${doc.pages} pages)" else ""}"
                    } else {
                        "Pick a PDF, .md or .txt file."
                    },
                ).apply {
                    setPadding(0, dp(8), 0, dp(16))
                },
        )
        if (message != null) col.addView(AiUi.label(this, message, 14f, AiUi.ERROR).apply { setPadding(0, 0, 0, dp(16)) })
        if (doc != null) col.addView(AiUi.button(this, "Choose what to generate", true) { showSheet() })
        col.addView(AiUi.button(this, if (doc != null) "Choose another file" else "Choose a file", doc == null) { choose() })
        col.addView(AiUi.button(this, "AI settings", false) { startActivity(Intent(this, AiSettingsActivity::class.java)) })
        col.addView(AiUi.disclaimer(this))
        show(col)
    }

    private fun showLoading(text: String) {
        phase = Phase.START
        val col = page()
        col.gravity = android.view.Gravity.CENTER
        col.addView(ProgressBar(this))
        col.addView(AiUi.label(this, text).apply { setPadding(0, dp(12), 0, 0) })
        show(col)
    }

    private fun open(picked: Uri) {
        try {
            contentResolver.takePersistableUriPermission(picked, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            // Not every provider allows keeping access; reading now is enough.
        }
        uri = picked
        info = null
        showLoading("Reading file\u2026")
        job =
            lifecycleScope.launch {
                try {
                    val found = extractor.inspect(picked)
                    info = found
                    showStart()
                    showSheet()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DocException) {
                    showStart(e.message)
                } catch (e: Exception) {
                    showStart("Could not open this file.")
                }
            }
    }

    // ---- Configuration bottom sheet ----

    private fun showSheet() {
        val doc = info ?: return
        sheet?.dismiss()
        var type = options?.type ?: OutType.QUIZ
        var count: Int? = options?.count ?: 10
        var lang = options?.language ?: OutLanguage.MATCH
        var focus = options?.focus ?: OutFocus.CONCEPTS
        val col = AiUi.column(this).apply { setPadding(dp(20), dp(16), dp(20), dp(24)) }
        col.addView(AiUi.label(this, "Generate", 20f, AiUi.TEXT, true))
        col.addView(AiUi.label(this, doc.name))
        var fromField: EditText? = null
        var toField: EditText? = null
        if (doc.isPdf) {
            col.addView(AiUi.heading(this, "PAGE RANGE (1\u2013${doc.pages})"))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val from = AiUi.field(this, "From", "1").apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER }
            val to =
                AiUi
                    .field(
                        this,
                        "To",
                        minOf(
                            doc.pages,
                            if (doc.pages >
                                40
                            ) {
                                15
                            } else {
                                doc.pages
                            },
                        ).toString(),
                    ).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER }
            row.addView(from, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            row.addView(to, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(row)
            fromField = from
            toField = to
        }
        col.addView(AiUi.heading(this, "OUTPUT"))
        col.addView(
            AiUi.radios(
                this,
                listOf("Multiple-choice quiz", "Anki flashcards: Basic (Q&A)", "Anki flashcards: Cloze deletions"),
                type.ordinal,
            ) {
                type = OutType.entries[it]
            },
        )
        col.addView(AiUi.heading(this, "TARGET COUNT"))
        val counts = listOf<Int?>(10, 20, 30, null)
        col.addView(AiUi.radios(this, listOf("10", "20", "30", "Auto"), counts.indexOf(count).coerceAtLeast(0)) { count = counts[it] })
        col.addView(AiUi.heading(this, "LANGUAGE"))
        col.addView(AiUi.radios(this, listOf("Match document", "English", "Arabic"), lang.ordinal) { lang = OutLanguage.entries[it] })
        col.addView(AiUi.heading(this, "FOCUS"))
        col.addView(
            AiUi.radios(this, listOf("Conceptual & definitions", "Exam / scenario & CLI"), focus.ordinal) {
                focus =
                    OutFocus.entries[it]
            },
        )
        val error = AiUi.label(this, "", 14f, AiUi.ERROR).apply { setPadding(0, dp(8), 0, 0) }
        col.addView(error)
        val dialog = BottomSheetDialog(this)
        col.addView(
            AiUi
                .button(this, "Generate", true) {
                    var from = 1
                    var to = 1
                    if (doc.isPdf) {
                        from = fromField
                            ?.text
                            .toString()
                            .trim()
                            .toIntOrNull() ?: 0
                        to = toField
                            ?.text
                            .toString()
                            .trim()
                            .toIntOrNull() ?: 0
                        if (from < 1 || to < from || to > doc.pages) {
                            error.text = "Enter a page range between 1 and ${doc.pages}."
                            return@button
                        }
                        if (to - from + 1 > MAX_PAGES) {
                            error.text = "Pick at most $MAX_PAGES pages at a time."
                            return@button
                        }
                    }
                    val chosen = GenOptions(type, count, lang, focus)
                    options = chosen
                    dialog.dismiss()
                    startRun(doc, from, to, chosen)
                }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16) },
        )
        dialog.setContentView(AiUi.scroll(this, col).apply { setBackgroundColor(AiUi.SURFACE) })
        dialog.setOnDismissListener { if (sheet === dialog) sheet = null }
        sheet = dialog
        dialog.show()
    }

    // ---- Generation ----

    private fun showProgress() {
        phase = Phase.PROGRESS
        val col = page()
        col.gravity = android.view.Gravity.CENTER
        col.addView(ProgressBar(this))
        val status = AiUi.label(this, "Starting\u2026", 15f, AiUi.TEXT).apply { setPadding(0, dp(16), 0, dp(24)) }
        status.gravity = android.view.Gravity.CENTER
        progress = status
        col.addView(status)
        col.addView(AiUi.button(this, "Cancel", false) { cancelRun() })
        show(col)
    }

    private fun status(text: String) {
        progress?.text = text
    }

    private fun cancelRun() {
        job?.cancel()
        job = null
        showStart("Cancelled.")
    }

    private fun startRun(
        doc: DocInfo,
        from: Int,
        to: Int,
        opts: GenOptions,
    ) {
        val source = uri ?: return
        showProgress()
        job =
            lifecycleScope.launch {
                try {
                    status(if (doc.isPdf) "Reading pages $from\u2013$to\u2026" else "Reading file\u2026")
                    val (pages, images) =
                        extractor.extract(source, doc, from, to, renderScanned = true) { p ->
                            runOnUiThread { status("Reading page $p of $to\u2026") }
                        }
                    val chunks = GenPlan.chunk(pages)
                    if (chunks.isEmpty() || (chunks.all { it.text.isBlank() } && images.isEmpty())) {
                        throw AiException("No readable text found in these pages.")
                    }
                    val out = GenRunner(AiClient(settings.config())).run(opts, chunks, images) { status(it) }
                    showPreview(doc, opts, out)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DocException) {
                    showStart(e.message)
                } catch (e: AiException) {
                    showStart(e.message)
                } catch (e: Exception) {
                    showStart("Something went wrong while generating. Try a smaller page range.")
                }
            }
    }

    // ---- Preview and edit ----

    private fun showPreview(
        doc: DocInfo,
        opts: GenOptions,
        out: GenOutput,
    ) {
        phase = Phase.PREVIEW
        questions.clear()
        cards.clear()
        checked.clear()
        questions.addAll(out.questions)
        cards.addAll(out.cards)
        val n = if (opts.type == OutType.QUIZ) questions.size else cards.size
        repeat(n) { checked.add(true) }
        val base = doc.name.substringBeforeLast('.').ifBlank { "Generated" }
        quizName = out.name.ifBlank { base }
        deckName = out.name.ifBlank { base }
        renderPreview(opts, out.warning, out.dropped)
    }

    private fun selectedCount() = checked.count { it }

    private fun renderPreview(
        opts: GenOptions,
        warning: String?,
        dropped: Int,
    ) {
        val isQuiz = opts.type == OutType.QUIZ
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = AiUi.column(this).apply { setPadding(dp(16), dp(12), dp(16), dp(8)) }
        head.addView(AiUi.label(this, "Review before saving", 20f, AiUi.TEXT, true))
        val notes = ArrayList<String>()
        if (warning != null) notes.add(warning)
        if (dropped > 0) notes.add("$dropped malformed item(s) were skipped.")
        notes.add("Tap an item to edit it. Uncheck the ones you do not want.")
        head.addView(AiUi.label(this, notes.joinToString("\n"), 13f, if (warning != null) AiUi.ERROR else AiUi.MUTED))
        val nameField = AiUi.field(this, if (isQuiz) "Quiz name" else "New deck name", if (isQuiz) quizName else deckName)
        nameField.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int,
                ) = Unit

                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int,
                ) {
                    if (isQuiz) quizName = s.toString() else deckName = s.toString()
                }

                override fun afterTextChanged(s: android.text.Editable?) = Unit
            },
        )
        head.addView(nameField, 0)
        root.addView(head)
        val list = AiUi.column(this).apply { setPadding(dp(12), 0, dp(12), dp(12)) }
        val total = checked.size
        for (i in 0 until total) list.addView(itemRow(opts, i))
        val scroll = AiUi.scroll(this, list)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val bar =
            AiUi.column(this).apply {
                setBackgroundColor(AiUi.SURFACE)
                setPadding(dp(16), dp(12), dp(16), dp(8))
            }
        if (!isQuiz) {
            bar.addView(AiUi.button(this, "Pick existing deck", false) { pickDeck(nameField) })
        }
        val save =
            AiUi.button(
                this,
                if (isQuiz) "Save Quiz ($total questions)" else "Add $total Cards to Deck",
                true,
            ) { save(opts) }
        save.tag = SAVE_TAG
        bar.addView(save)
        bar.addView(AiUi.disclaimer(this))
        root.addView(bar)
        refreshSave(opts, root)
        show(root)
    }

    private fun refreshSave(
        opts: GenOptions,
        root: View,
    ) {
        val b = root.findViewWithTag<MaterialButton>(SAVE_TAG) ?: return
        val n = selectedCount()
        b.text = if (opts.type == OutType.QUIZ) "Save Quiz ($n questions)" else "Add $n Cards to Deck"
        b.isEnabled = n > 0
    }

    private fun itemRow(
        opts: GenOptions,
        index: Int,
    ): View {
        val isQuiz = opts.type == OutType.QUIZ
        val row =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = AiUi.rounded(this@AiGeneratorActivity, AiUi.SURFACE)
                setPadding(dp(8), dp(8), dp(12), dp(8))
                layoutParams =
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
            }
        val box =
            CheckBox(this).apply {
                isChecked = checked[index]
                buttonTintList =
                    android.content.res.ColorStateList
                        .valueOf(AiUi.accent(this@AiGeneratorActivity))
                setOnCheckedChangeListener { _, on ->
                    checked[index] = on
                    refreshSave(opts, content.getChildAt(0))
                }
            }
        val text = AiUi.column(this)
        if (isQuiz) {
            val q = questions[index]
            text.addView(AiUi.label(this, "${index + 1}. ${q.stem}", 15f, AiUi.TEXT, true))
            q.options.forEachIndexed { i, o ->
                val right = i in q.correct
                text.addView(AiUi.label(this, "${if (right) "\u2713" else "\u2022"} $o", 14f, if (right) AiUi.OK else AiUi.MUTED))
            }
            if (q.explanation.isNotEmpty()) text.addView(AiUi.label(this, q.explanation, 12f))
        } else {
            val c = cards[index]
            text.addView(AiUi.label(this, c.front, 15f, AiUi.TEXT, true))
            if (c.back.isNotEmpty()) text.addView(AiUi.label(this, c.back, 14f))
            if (c.tags.isNotEmpty()) text.addView(AiUi.label(this, c.tags.joinToString(" ") { "#$it" }, 12f, AiUi.accent(this)))
        }
        text.setOnClickListener { if (isQuiz) editQuestion(opts, index) else editCard(opts, index) }
        row.addView(box)
        row.addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun editCard(
        opts: GenOptions,
        index: Int,
    ) {
        val c = cards[index]
        val col = AiUi.column(this).apply { setPadding(dp(20), dp(12), dp(20), 0) }
        val front = AiUi.field(this, "Front", c.front, multiline = true)
        val back = AiUi.field(this, "Back", c.back, multiline = true)
        col.addView(front)
        col.addView(back)
        AlertDialog
            .Builder(this)
            .setTitle("Edit card")
            .setView(AiUi.scroll(this, col))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val f = GenParser.clean(front.text.toString())
                val b = GenParser.clean(back.text.toString())
                val valid =
                    if (opts.type ==
                        OutType.CLOZE
                    ) {
                        Regex("\\{\\{c\\d+::.+?\\}\\}").containsMatchIn(f)
                    } else {
                        f.isNotEmpty() && b.isNotEmpty()
                    }
                if (valid) {
                    cards[index] = c.copy(front = f, back = b)
                    renderPreview(opts, null, 0)
                } else {
                    showThemedToast(
                        this,
                        if (opts.type ==
                            OutType.CLOZE
                        ) {
                            "A cloze card needs {{c1::...}}"
                        } else {
                            "Front and back are required"
                        },
                        true,
                    )
                }
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editQuestion(
        opts: GenOptions,
        index: Int,
    ) {
        val q = questions[index]
        val col = AiUi.column(this).apply { setPadding(dp(20), dp(12), dp(20), 0) }
        val stem = AiUi.field(this, "Question", q.stem, multiline = true)
        col.addView(stem)
        val fields = ArrayList<EditText>()
        val boxes = ArrayList<CheckBox>()
        q.options.forEachIndexed { i, o ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val box = CheckBox(this).apply { isChecked = i in q.correct }
            val f = AiUi.field(this, "Option ${'A' + i}", o)
            line.addView(box)
            line.addView(f, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(line)
            fields.add(f)
            boxes.add(box)
        }
        col.addView(AiUi.label(this, "Tick every correct option."))
        val why = AiUi.field(this, "Explanation", q.explanation, multiline = true)
        col.addView(why)
        AlertDialog
            .Builder(this)
            .setTitle("Edit question")
            .setView(AiUi.scroll(this, col))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val s = GenParser.clean(stem.text.toString())
                val o = fields.map { GenParser.clean(it.text.toString(), 300) }
                val right = boxes.indices.filter { boxes[it].isChecked }
                if (s.isNotEmpty() && o.all { it.isNotEmpty() } && right.isNotEmpty() && right.size < o.size) {
                    questions[index] = QuestionDraft(s, o, right, GenParser.clean(why.text.toString(), 500))
                    renderPreview(opts, null, 0)
                } else {
                    showThemedToast(this, "Fill every field and tick at least one (not all) correct option", false)
                }
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickDeck(nameField: EditText) {
        lifecycleScope.launch {
            val names =
                try {
                    withCol { decks.allNamesAndIds(skipEmptyDefault = false, includeFiltered = false).map { it.name } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
            if (names.isEmpty()) return@launch
            AlertDialog
                .Builder(this@AiGeneratorActivity)
                .setTitle("Destination deck")
                .setItems(names.toTypedArray()) { _, which ->
                    deckName = names[which]
                    nameField.setText(deckName)
                }.show()
        }
    }

    // ---- Saving ----

    private fun save(opts: GenOptions) {
        if (selectedCount() == 0) return
        if (opts.type == OutType.QUIZ) saveQuiz() else saveCards(opts)
    }

    private fun saveQuiz() {
        val chosen = questions.filterIndexed { i, _ -> checked[i] }
        val text = GenParser.toQuizText(chosen)
        if (QuizImport.parse(text) !is QuizImport.Result.Ok) {
            showThemedToast(this, "Could not save: a question has an invalid format. Edit or uncheck it.", false)
            return
        }
        val name = quizName.ifBlank { "Generated quiz" }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { QuizStore(File(filesDir, "quizzes")).save(name, text, chosen.size) }
            showThemedToast(this@AiGeneratorActivity, "Saved quiz with ${chosen.size} questions", true)
            setResult(RESULT_OK)
            finish()
        }
    }

    private fun saveCards(opts: GenOptions) {
        val chosen = cards.filterIndexed { i, _ -> checked[i] }
        val deck = deckName.trim().ifBlank { "Generated" }
        val cloze = opts.type == OutType.CLOZE
        val rows = chosen.map { Triple(it.front.htmlEncode(), it.back.htmlEncode(), it.tags) }
        lifecycleScope.launch {
            val added =
                try {
                    withCol {
                        val notetype =
                            if (cloze) {
                                notetypes.all().firstOrNull { it.isCloze }
                            } else {
                                notetypes.byName("Basic") ?: notetypes.current()
                            }
                        if (notetype == null) {
                            -1
                        } else {
                            val did = decks.id(deck)
                            var n = 0
                            rows.forEach { (front, back, tags) ->
                                val note = newNote(notetype)
                                note.setField(0, front)
                                if (note.fields.size >= 2) note.setField(1, back)
                                note.tags = tags.toMutableList()
                                addNote(note, did)
                                n++
                            }
                            n
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    -1
                }
            if (added >= 0) {
                showThemedToast(this@AiGeneratorActivity, "$added cards added to $deck", false)
                setResult(RESULT_OK)
                finish()
            } else {
                showThemedToast(this@AiGeneratorActivity, "Could not add the cards. Nothing was saved.", false)
            }
        }
    }

    private companion object {
        const val MAX_PAGES = 150
        const val SAVE_TAG = "ai_save"
    }
}
