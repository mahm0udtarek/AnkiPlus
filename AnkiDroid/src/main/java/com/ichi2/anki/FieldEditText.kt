// SPDX-License-Identifier: GPL-3.0-or-later
// SPDX-FileCopyrightText: Copyright (c) 2015 Timothy Rae <perceptualchaos2@gmail.com>

package com.ichi2.anki

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.LocaleList
import android.os.Parcelable
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ReplacementSpan
import android.util.AttributeSet
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.annotation.VisibleForTesting
import com.google.android.material.color.MaterialColors
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.utils.annotation.KotlinCleanup
import com.ichi2.anki.servicelayer.NoteService
import com.ichi2.anki.snackbar.showSnackbar
import com.ichi2.ui.FixedEditText
import com.ichi2.utils.ClipboardUtil.getDescription
import com.ichi2.utils.ClipboardUtil.getPlainText
import com.ichi2.utils.ClipboardUtil.getUri
import com.ichi2.utils.ClipboardUtil.hasMedia
import kotlinx.parcelize.Parcelize
import timber.log.Timber
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import com.ichi2.anki.common.android.R as CommonR

class FieldEditText :
    FixedEditText,
    NoteService.NoteField {
    override var ord = 0
    private var origBackground: Drawable? = null
    private var selectionChangeListener: TextSelectionListener? = null
    private var pasteListener: PasteListener? = null

    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    var clipboard: ClipboardManager? = null

    constructor(context: Context?) : super(context!!)
    constructor(context: Context?, attr: AttributeSet?) : super(context!!, attr)
    constructor(context: Context?, attrs: AttributeSet?, defStyle: Int) : super(context!!, attrs, defStyle)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (shouldDisableExtendedTextUi()) {
            Timber.i("Disabling Extended Text UI")
            this.imeOptions = this.imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
    }

    private fun shouldDisableExtendedTextUi(): Boolean = this.context.sharedPrefs().getBoolean("disableExtendedTextUi", false)

    @KotlinCleanup("Simplify")
    override val fieldText: String?
        get() {
            val text = text ?: return null
            return text.toString()
        }

    /**
     * When false (the default) markup such as `<div>`, `</div>`, `<br>` and `&nbsp;` is drawn as nothing
     * (or as a small line-break mark), while the text itself still holds the exact HTML. Nothing is
     * rewritten, so cloze deletions, images, sounds and formatting buttons keep working.
     */
    var showRawHtml = false
        private set

    init {
        addTextChangedListener(
            object : TextWatcher {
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
                ) = Unit

                override fun afterTextChanged(s: Editable?) {
                    if (s != null) refreshCleanView(s)
                }
            },
        )
    }

    /** Switches between the clean view and the raw HTML view. Returns true when raw HTML is now shown. */
    fun toggleRawHtml(): Boolean {
        showRawHtml = !showRawHtml
        text?.let { refreshCleanView(it) }
        typeface = if (showRawHtml) Typeface.MONOSPACE else Typeface.DEFAULT
        return showRawHtml
    }

    private fun refreshCleanView(editable: Editable) {
        editable.getSpans(0, editable.length, HiddenTagSpan::class.java).forEach { editable.removeSpan(it) }
        if (showRawHtml) return
        var previous: MatchResult? = null
        for (m in HIDDEN_MARKUP.findAll(editable)) {
            val name = m.groupValues[1].lowercase()
            val closing = m.value.startsWith("</")
            val opensLine = !closing && (name == "div" || name == "p" || name == "br")
            val afterOpener =
                previous != null && previous.range.last + 1 == m.range.first &&
                    !previous.value.startsWith("</") && previous.groupValues[1].lowercase() in setOf("div", "p")
            val glyph =
                when {
                    name == "nbsp" -> " "
                    opensLine && m.range.first > 0 && !afterOpener -> LINE_BREAK_MARK
                    else -> null
                }
            editable.setSpan(HiddenTagSpan(glyph), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            previous = m
        }
    }

    /** Draws nothing for a piece of markup, or a dim [glyph] when it stands for a line break or a space. */
    private class HiddenTagSpan(
        private val glyph: String?,
    ) : ReplacementSpan() {
        override fun getSize(
            paint: Paint,
            text: CharSequence?,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?,
        ): Int = if (glyph == null) 0 else paint.measureText(glyph).toInt()

        override fun draw(
            canvas: Canvas,
            text: CharSequence?,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint,
        ) {
            val g = glyph ?: return
            val oldAlpha = paint.alpha
            paint.alpha = if (g == LINE_BREAK_MARK) 110 else oldAlpha
            canvas.drawText(g, x, y.toFloat(), paint)
            paint.alpha = oldAlpha
        }
    }

    fun init() {
        try {
            clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        } catch (e: Exception) {
            Timber.w(e)
        }
        minimumWidth = 400
        // Rounded 12dp field box on the AnkiPlus surface colour
        val pad = (12 * resources.displayMetrics.density).toInt()
        background =
            GradientDrawable().apply {
                cornerRadius = 12 * resources.displayMetrics.density
                setColor(context.getColor(R.color.ankiplus_surface_level_1))
            }
        setPadding(pad, pad, pad, pad)
        val onSurface = com.google.android.material.R.attr.colorOnSurface
        setTextColor(MaterialColors.getColor(this, onSurface, 0xFF1E293B.toInt()))
        origBackground = background
        // Fixes bug where new instances of this object have wrong colors, probably
        // from some reuse mechanic in Android.
        setDefaultStyle()
    }

    fun setPasteListener(pasteListener: PasteListener) {
        this.pasteListener = pasteListener
    }

    override fun onSelectionChanged(
        selStart: Int,
        selEnd: Int,
    ) {
        if (selectionChangeListener != null) {
            try {
                selectionChangeListener!!.onSelectionChanged(selStart, selEnd)
            } catch (e: Exception) {
                Timber.w(e, "mSelectionChangeListener")
            }
        }
        super.onSelectionChanged(selStart, selEnd)
    }

    fun setHintLocale(locale: Locale) {
        Timber.d("Setting hint locale to '%s'", locale)
        imeHintLocales = LocaleList(locale)
    }

    /**
     * Modify the style of this view to represent a duplicate field.
     */
    fun setDupeStyle() {
        setBackgroundColor(MaterialColors.getColor(context, CommonR.attr.duplicateColor, 0))
    }

    /**
     * Restore the default style of this view.
     */
    fun setDefaultStyle() {
        background = origBackground
    }

    fun setContent(
        content: String?,
        replaceNewLine: Boolean,
    ) {
        val text = if (content == null) "" else convertBrToNewline(content, replaceNewLine)
        setText(text)
    }

    override fun onSaveInstanceState(): Parcelable {
        val state = super.onSaveInstanceState()
        return SavedState(state, ord)
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        // The current function is called both by Ctrl+V and pasting from the context menu
        // It does not deal with drag and drop
        if (id == android.R.id.paste) {
            if (hasMedia(clipboard)) {
                return onPaste(getUri(clipboard), getDescription(clipboard))
            }
            return pastePlainText()
        }
        return super.onTextContextMenuItem(id)
    }

    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    fun pastePlainText(): Boolean {
        getPlainText(clipboard, context)?.let { pasted ->
            val start = min(selectionStart, selectionEnd)
            val end = max(selectionStart, selectionEnd)
            setText(
                text!!.substring(0, start) + pasted + text!!.substring(end),
            )
            setSelection(start + pasted.length)
            return true
        }
        return false
    }

    private fun onPaste(
        mediaUri: Uri?,
        description: ClipDescription?,
    ): Boolean =
        if (mediaUri == null) {
            false
        } else {
            try {
                pasteListener!!.onPaste(this, mediaUri, description)
            } catch (e: Exception) {
                Timber.w(e, "Failed to paste media")
                showSnackbar(context.getString(CommonString.multimedia_editor_something_wrong))
                false
            }
        }

    override fun onRestoreInstanceState(state: Parcelable) {
        if (state !is SavedState) {
            super.onRestoreInstanceState(state)
            return
        }
        super.onRestoreInstanceState(state.superState)
        ord = state.ord
    }

    fun setCapitalize(value: Boolean) {
        val inputType = this.inputType
        this.inputType =
            if (value) {
                inputType or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            } else {
                inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES.inv()
            }
    }

    val isCapitalized: Boolean
        get() = this.inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES == InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

    @Parcelize
    internal class SavedState(
        val state: Parcelable?,
        val ord: Int,
    ) : BaseSavedState(state)

    interface TextSelectionListener {
        fun onSelectionChanged(
            selStart: Int,
            selEnd: Int,
        )
    }

    fun interface PasteListener {
        fun onPaste(
            editText: EditText,
            uri: Uri?,
            description: ClipDescription?,
        ): Boolean
    }

    companion object {
        val NEW_LINE: String = System.getProperty("line.separator")!!

        private const val LINE_BREAK_MARK = "\u21B5 "

        /** Markup that the clean view hides: layout tags and the non-breaking space entity. */
        private val HIDDEN_MARKUP =
            Regex("</?(div|p|br|span|font|b|i|u|strong|em|ul|ol|li)\\b[^>]*>|&(nbsp);", RegexOption.IGNORE_CASE)

        /** Converts stored `<br>` HTML line breaks to [NEW_LINE], matching [setContent]'s handling. */
        fun convertBrToNewline(
            content: String,
            replaceNewLine: Boolean,
        ): String = if (replaceNewLine) content.replace("<br(\\s*/*)>".toRegex(), NEW_LINE) else content
    }
}
