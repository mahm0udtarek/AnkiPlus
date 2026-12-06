// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Small view helpers shared by the AI generator screens (Midnight Navy look).
package com.ichi2.anki.aigen

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.ichi2.anki.R

internal object AiUi {
    val BG = 0xFF0B121E.toInt()
    val SURFACE = 0xFF131F33.toInt()
    val STROKE = 0xFF24344F.toInt()
    val TEXT = 0xFFE6EDF7.toInt()
    val MUTED = 0xFF9FB0C8.toInt()
    val OK = 0xFF4CD08A.toInt()
    val ERROR = 0xFFFF7B7B.toInt()

    fun dp(
        c: Context,
        v: Int,
    ): Int = (v * c.resources.displayMetrics.density).toInt()

    fun accent(c: Context): Int = ContextCompat.getColor(c, R.color.ankiplus_primary_teal)

    fun rounded(
        c: Context,
        fill: Int,
        stroke: Int = STROKE,
        radiusDp: Int = 16,
    ): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(c, radiusDp).toFloat()
            setStroke(dp(c, 1), stroke)
        }

    fun label(
        c: Context,
        text: String,
        size: Float = 14f,
        color: Int = MUTED,
        bold: Boolean = false,
    ): TextView =
        TextView(c).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    /** Google Play AI-generated content notice, shown on the generator start and preview screens. */
    fun disclaimer(c: Context): TextView =
        label(c, c.getString(R.string.cardplus_ai_disclaimer), 12f, MUTED).apply {
            setPadding(0, dp(c, 8), 0, dp(c, 4))
            gravity = Gravity.CENTER_HORIZONTAL
        }

    fun heading(
        c: Context,
        text: String,
    ): TextView =
        label(c, text, 13f, accent(c), true).apply {
            setPadding(0, dp(c, 16), 0, dp(c, 6))
            ViewCompat.setAccessibilityHeading(this, true)
        }

    fun field(
        c: Context,
        hint: String,
        text: String = "",
        password: Boolean = false,
        multiline: Boolean = false,
        uri: Boolean = false,
    ): EditText =
        EditText(c).apply {
            this.hint = hint
            setText(text)
            setTextColor(TEXT)
            setHintTextColor(MUTED)
            textSize = 15f
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            background = rounded(c, SURFACE, radiusDp = 12)
            setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12))
            inputType =
                when {
                    password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    uri -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                    else -> InputType.TYPE_CLASS_TEXT
                }
            layoutParams =
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(c, 8)
                }
        }

    fun button(
        c: Context,
        text: String,
        filled: Boolean,
        onClick: () -> Unit,
    ): MaterialButton =
        MaterialButton(c).apply {
            this.text = text
            isAllCaps = false
            textSize = 16f
            cornerRadius = dp(c, 16)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(c, 52)
            if (filled) {
                backgroundTintList = ColorStateList.valueOf(accent(c))
                setTextColor(0xFF04141A.toInt())
            } else {
                backgroundTintList = ColorStateList.valueOf(SURFACE)
                setTextColor(TEXT)
                strokeColor = ColorStateList.valueOf(STROKE)
                strokeWidth = dp(c, 1)
            }
            layoutParams =
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(c, 10)
                }
            setOnClickListener { onClick() }
        }

    /** A vertical list of radio buttons. [onChange] gets the selected index. */
    fun radios(
        c: Context,
        options: List<String>,
        selected: Int,
        onChange: (Int) -> Unit,
    ): RadioGroup =
        RadioGroup(c).apply {
            orientation = RadioGroup.VERTICAL
            val ids = options.map { View.generateViewId() }
            options.forEachIndexed { i, text ->
                addView(
                    RadioButton(c).apply {
                        id = ids[i]
                        this.text = text
                        textSize = 15f
                        setTextColor(TEXT)
                        buttonTintList = ColorStateList.valueOf(accent(c))
                        textDirection = View.TEXT_DIRECTION_ANY_RTL
                        minHeight = dp(c, 44)
                    },
                )
            }
            check(ids[selected])
            setOnCheckedChangeListener { _, checkedId -> onChange(ids.indexOf(checkedId)) }
        }

    fun column(c: Context): LinearLayout =
        LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
        }

    /** Applies system bar and keyboard insets as padding so nothing hides behind them. */
    fun insets(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
                )
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
    }

    fun scroll(
        activity: Activity,
        content: View,
    ): ScrollView =
        ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content)
        }
}
