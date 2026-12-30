package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Общие кирпичики окон настроек: подписи, карточки, поля, кнопки-«таблетки». [busy] — идёт сетевое действие, кнопки не нажимаются. */
internal class DialogKit(val a: MainActivity, private val busy: () -> Boolean = { false }) {
    private val dp = a.resources.displayMetrics.density
    fun px(v: Float) = (v * dp).toInt()

        fun label(text: String, size: Float = 13.5f, color: Int = Ui.TEXT2, top: Float = 0f) = TextView(a).apply {
            this.text = text; textSize = size; setTextColor(color); setLineSpacing(0f, 1.1f)
            setPadding(0, px(top), 0, px(4f))
        }
        fun card() = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassDrawable(a, 18f)
            setPadding(px(14f), px(12f), px(14f), px(12f))
        }
        fun field(hint: Int, value: String, type: Int) = EditText(a).apply {
            setHint(hint); setText(value)
            setHintTextColor(Ui.TEXT3); setTextColor(Ui.TEXT)
            textSize = 15f; maxLines = 1; inputType = type
            background = GlassDrawable(a, 16f, Ui.ink(0x10))
            setPadding(px(14f), px(10f), px(14f), px(10f))
        }
        fun pill(text: String, filled: Boolean = false, onClick: () -> Unit) = TextView(a).apply {
            this.text = text
            gravity = Gravity.CENTER
            textSize = 14.5f
            typeface = Ui.medium
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            setPadding(px(12f), 0, px(12f), 0)
            setTextColor(if (filled) Ui.ON_ACCENT else Ui.primary)
            background = if (filled) Ui.pill(a, Ui.primary)
            else Ui.pill(a, Ui.withAlpha(Ui.primary, 0.12f), Ui.withAlpha(Ui.primary, 0.3f))
            foreground = Ui.ripple(a, 100f)
            setOnClickListener { if (!busy()) onClick() }
        }
        /**
         * A [text] of the summary and at its end an outlined [button] to do something about it; a long press on the button shows
         * [title] and [help]. If there is little room (large font, narrow screen), the button is under the text.
         */
        fun action(text: String, color: Int, button: Int, title: Int, help: Int, onClick: () -> Unit) = LinearLayout(a).apply {
            val beside = a.resources.configuration.run { screenWidthDp / fontScale } >= 300
            orientation = if (beside) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if (beside) Gravity.CENTER_VERTICAL else Gravity.START
            setPadding(0, 0, 0, px(if (beside) 8f else 16f))   // under its text, the button must be closer to it than to the next one
            addView(label(text, 14f, color).apply { setPadding(0, 0, 0, 0) },
                if (beside) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2))
            addView(a.button(a.getString(button), false, Ui.onHero, onClick).apply {
                // the button is as wide as its text, so the text must not adapt to the width of the button
                setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
                textSize = 14f
                contentDescription = "${this.text}: $text"   // TalkBack: what it changes
                Help.attach(this, title, help)
            }, LinearLayout.LayoutParams(-2, px(40f)).apply { if (beside) marginStart = px(12f) else topMargin = px(6f) })
        }
        fun gap(h: Float) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(h) }
}

/**
 * Put the cursor at the end of [field] in a [dialog] already shown and styled, and open the [keyboard]. Posted after the
 * step that [Ui.glassDialog] posts: it may move the content into another parent, which clears the focus.
 */
internal fun focusField(dialog: AlertDialog, field: EditText, keyboard: Boolean = true) {
    dialog.window?.decorView?.post {
        field.requestFocus()
        field.setSelection(field.text.length)
        if (keyboard) showKeyboard(field)
    }
}

/** Open the keyboard for [field] as soon as its window has the focus: earlier the system ignores the request. */
private fun showKeyboard(field: View) {
    val ask = Runnable { field.context.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
    if (field.hasWindowFocus()) { ask.run(); return }
    field.viewTreeObserver.addOnWindowFocusChangeListener(object : ViewTreeObserver.OnWindowFocusChangeListener {
        override fun onWindowFocusChanged(hasFocus: Boolean) {
            if (!hasFocus) return
            field.viewTreeObserver.removeOnWindowFocusChangeListener(this)
            field.post(ask)
        }
    })
}
