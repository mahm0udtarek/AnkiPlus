// SPDX-License-Identifier: GPL-3.0-or-later
// SPDX-FileCopyrightText: Copyright (c) 2026 AnkiPlus contributors

package com.ichi2.anki

import android.content.res.ColorStateList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.ichi2.anki.CollectionManager.withCol
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * AnkiPlus "Add" sheet: one place for new deck / new card / import.
 *
 * This is additive: the upstream "+" button menu, the full note editor and the import dialog
 * are unchanged and are reused from here.
 */
internal fun DeckPicker.showAnkiPlusAddSheet() {
    val dialog = BottomSheetDialog(this)
    val pad = dp(16)
    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(12), pad, pad)
            setBackgroundColor(getColor(R.color.ankiplus_card))
        }
    root.addView(
        TextView(this).apply {
            setText(R.string.ankiplus_add_title)
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(onSurfaceColor())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            ViewCompat.setAccessibilityHeading(this, true)
        },
    )

    fun row(
        @StringRes label: Int,
        @DrawableRes icon: Int,
        action: () -> Unit,
    ) = root.addView(
        sheetButton(label, icon) {
            dialog.dismiss()
            action()
        },
    )
    row(R.string.ankiplus_add_new_card, R.drawable.ic_add_note) { showAnkiPlusQuickAdd() }
    row(R.string.ankiplus_add_new_deck, R.drawable.ic_add_deck_filled) { showCreateDeckDialog() }
    row(R.string.ankiplus_add_import, R.drawable.ic_file_download_white) { showImportDialog() }
    dialog.setContentView(root)
    dialog.show()
}

/** Quick add: Front/Back form that adds a Basic note to the currently selected deck. */
internal fun DeckPicker.showAnkiPlusQuickAdd() {
    val dialog = BottomSheetDialog(this)
    val pad = dp(16)
    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(12), pad, pad)
            setBackgroundColor(getColor(R.color.ankiplus_card))
        }
    val deckLine =
        TextView(this).apply {
            textSize = 14f
            setTextColor(getColor(R.color.ankiplus_stat_blue))
            setPadding(dp(4), 0, dp(4), dp(8))
        }
    val front = field(R.string.ankiplus_add_front, multiline = false)
    val back = field(R.string.ankiplus_add_back, multiline = true)
    val status =
        TextView(this).apply {
            textSize = 14f
            setTextColor(onSurfaceColor())
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
    var deckId: Long? = null
    var added = 0
    lifecycleScope.launch {
        val info =
            withCol {
                val id = viewModel.focusedDeck ?: decks.selected()
                id to decks.name(id)
            }
        deckId = info.first
        deckLine.text = getString(R.string.ankiplus_add_to_deck, info.second)
    }
    val save =
        MaterialButton(this).apply {
            setText(R.string.ankiplus_add_save)
            minHeight = dp(56)
            cornerRadius = dp(28)
            textSize = 16f
            // dark enough for white text (WCAG AA), in both light and dark themes
            backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#0879BE"))
            setTextColor(android.graphics.Color.WHITE)
        }

    fun submit() {
        val f = front.text.toString()
        val b = back.text.toString()
        val target = deckId
        if (target == null || !AnkiPlusLogic.quickAddValid(f)) {
            status.setText(R.string.ankiplus_add_front_required)
            front.requestFocus()
            return
        }
        save.isEnabled = false
        lifecycleScope.launch {
            val error =
                try {
                    withCol {
                        val notetype =
                            notetypes.byName("Basic") ?: notetypes.current()
                        val note = newNote(notetype)
                        if (note.fields.size < 2) {
                            "fields"
                        } else {
                            note.setField(0, f.trim())
                            note.setField(1, b.trim())
                            addNote(note, target)
                            null
                        }
                    }
                } catch (e: Exception) {
                    Timber.w(e, "AnkiPlus quick add failed")
                    e.message ?: "error"
                }
            save.isEnabled = true
            if (error == null) {
                added++
                front.text.clear()
                back.text.clear()
                front.requestFocus()
                status.text = resources.getQuantityString(R.plurals.ankiplus_add_added, added, added)
                // refresh counts on the deck list
                viewModel.updateDeckList()
            } else {
                // keep what the user typed so nothing is lost
                status.setText(R.string.ankiplus_add_failed)
            }
        }
    }
    save.setOnClickListener { submit() }
    val full =
        sheetButton(R.string.ankiplus_add_full_editor, R.drawable.ic_add_note) {
            dialog.dismiss()
            viewModel.addNote(deckId, true)
        }
    root.addView(deckLine)
    root.addView(front)
    root.addView(back)
    root.addView(status)
    root.addView(save, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    root.addView(full)
    dialog.setContentView(root)
    // keep the sheet above the keyboard
    dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    dialog.show()
    front.requestFocus()
}

private fun DeckPicker.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

private fun DeckPicker.onSurfaceColor(): Int =
    MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, android.graphics.Color.BLACK)

private fun DeckPicker.field(
    @StringRes hint: Int,
    multiline: Boolean,
): EditText =
    EditText(this).apply {
        setHint(hint)
        textSize = 18f
        minHeight = dp(56)
        setTextColor(onSurfaceColor())
        gravity = Gravity.START or Gravity.TOP
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        inputType =
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
        if (!multiline) imeOptions = EditorInfo.IME_ACTION_NEXT
        layoutParams =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
    }

private fun DeckPicker.sheetButton(
    @StringRes label: Int,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
): MaterialButton =
    MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
        setText(label)
        setIconResource(icon)
        iconTint = ColorStateList.valueOf(onSurfaceColor())
        setTextColor(onSurfaceColor())
        textSize = 16f
        isAllCaps = false
        minHeight = dp(56)
        cornerRadius = dp(28)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        layoutParams =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        setOnClickListener { onClick() }
    }
