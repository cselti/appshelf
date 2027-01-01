package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** Общие кирпичики окон настроек: подписи, карточки, поля, кнопки-«таблетки». [busy] — идёт сетевое действие, кнопки не нажимаются. */
internal class DialogKit(val a: MainActivity, private val busy: () -> Boolean = { false }) {
    private val dp = a.resources.displayMetrics.density
    fun px(v: Float) = (v * dp).toInt()
    /** Is there room for texts and buttons side by side? Not with a large font or on a narrow screen. */
    val roomy = a.resources.configuration.run { screenWidthDp / fontScale } >= 300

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
        /** A field to search in a window; [change] gets the new text, trimmed. */
        fun search(hint: Int, value: String = "", change: (String) -> Unit) = EditText(a).apply {
            setHint(hint); setText(value)
            setHintTextColor(Ui.TEXT3); setTextColor(Ui.TEXT)
            textSize = 15f; maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT
            background = GlassDrawable(a, 22f, Ui.ink(0x10))
            setPadding(px(16f), px(10f), px(16f), px(10f))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = change(s?.toString().orEmpty().trim())
            })
        }
        /** A switch over the whole width; [change] gets its new state. */
        fun switch(text: Int, on: Boolean, change: (Boolean) -> Unit) = Switch(a).apply {
            setText(text); textSize = 16f; setTextColor(Ui.TEXT)
            minHeight = px(52f)
            val checked = intArrayOf(android.R.attr.state_checked)
            thumbTintList = ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(Ui.primary, Ui.TEXT3))
            trackTintList = ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(Ui.withAlpha(Ui.primary, 0.5f), Ui.ink(0x33)))
            isChecked = on
            setOnCheckedChangeListener { _, now -> Haptics.play(Haptics.Kind.TICK); change(now) }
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
            orientation = if (roomy) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if (roomy) Gravity.CENTER_VERTICAL else Gravity.START
            setPadding(0, 0, 0, px(if (roomy) 8f else 16f))   // under its text, the button must be closer to it than to the next one
            addView(label(text, 14f, color).apply { setPadding(0, 0, 0, 0) },
                if (roomy) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2))
            addView(a.button(a.getString(button), false, Ui.onHero, onClick).apply {
                // the button is as wide as its text, so the text must not adapt to the width of the button
                setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
                textSize = 14f
                contentDescription = "${this.text}: $text"   // TalkBack: what it changes
                Help.attach(this, title, help)
            }, LinearLayout.LayoutParams(-2, px(40f)).apply { if (roomy) marginStart = px(12f) else topMargin = px(6f) })
        }
        /** A thin line between two parts of a window. */
        fun divider() = View(a).apply {
            setBackgroundColor(Ui.ink(0x1F))
            layoutParams = LinearLayout.LayoutParams(-1, px(1f).coerceAtLeast(1)).apply { topMargin = px(6f); bottomMargin = px(6f) }
        }
        fun icon(image: Int, color: Int, size: Float) = ImageView(a).apply {
            setImageResource(image)
            imageTintList = ColorStateList.valueOf(color)
            layoutParams = LinearLayout.LayoutParams(px(size), px(size))
        }
        /** A button of a row of several: the icon [image] above its [text], which may take two lines, in the size [sp]. */
        fun tile(image: Int, text: String, sp: Float, onClick: () -> Unit) = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(2f), px(10f), px(2f), px(8f))
            background = Ui.ripple(a, 14f)
            contentDescription = text
            addView(icon(image, Ui.primary, 24f))
            addView(TextView(a).apply {
                this.text = text
                textSize = sp; setTextColor(Ui.TEXT); gravity = Gravity.CENTER
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, px(6f), 0, 0)
            })
            setOnClickListener { onClick() }
        }
        /** A button over the whole width: the icon [image] and its [text]; a [danger] is red. */
        fun line(image: Int, text: String, danger: Boolean = false, onClick: () -> Unit) = wide(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(44f)
            // moved by the empty margin of the picture, so that it starts where the texts do
            addView(icon(image, if (danger) Ui.HOT else Ui.primary, 22f).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = -px(3f) })
            addView(TextView(a).apply {
                this.text = text
                textSize = 15f; setTextColor(if (danger) Ui.HOT else Ui.TEXT)
                setPadding(px(16f), px(4f), 0, px(4f))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }, onClick)
        /**
         * A row of something to do: [lead] (an icon or a mark, 24 dp wide unless it says otherwise), the [title] and under it [sub] in
         * [subColor]; at its end a [button], a chevron, or nothing. A tap on the row does [onClick]. With [onButton] the button is a target
         * of its own behind a thin line, else it only says what the row does. [enabled] is about the button. The button stands beside the
         * texts only while they keep enough room: not with a large font, a narrow screen, or a long word in the title or on the button.
         * There a text that is too long even for the whole width is made smaller. A long press on the button explains the row, as on the row.
         */
        fun row(lead: View, title: String, sub: CharSequence, subColor: Int = Ui.TEXT2, button: String? = null, onButton: (() -> Unit)? = null,
                chevron: Boolean = false, enabled: Boolean = true, onClick: () -> Unit): LinearLayout {
            val name = TextView(a).apply { text = title; textSize = 16f; setTextColor(Ui.TEXT) }
            val texts = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(name)
                if (sub.isNotEmpty()) addView(TextView(a).apply {
                    text = sub; textSize = 13f; setTextColor(subColor); setLineSpacing(0f, 1.1f); setPadding(0, px(1f), 0, 0)
                })
            }
            val head = LinearLayout(a).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(lead, lead.layoutParams ?: LinearLayout.LayoutParams(px(24f), px(24f)))
                addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(14f); marginEnd = px(8f) })
                if (chevron) addView(icon(R.drawable.ic_chevron, Ui.TEXT3, 22f))
            }
            val action = button?.let { label ->
                pill(label) { (onButton ?: onClick)() }.apply {
                    setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)   // as wide as its text
                    textSize = 14f
                    maxLines = 2; minHeight = px(40f)   // two only if it does not fit in the smallest size either
                    isEnabled = enabled; alpha = if (enabled) 1f else 0.5f
                    // TalkBack: what it is about; a button that only repeats the row is not a second stop
                    if (onButton != null) contentDescription = "$label: $title" else importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    Haptics.onClick(this)
                }
            }
            val full = action?.textSize ?: 0f
            /** The width of the button with its text in the full size. */
            val wanted = action?.let { kotlin.math.ceil(it.paint.measureText(button)).toInt() + it.paddingLeft + it.paddingRight } ?: 0
            val line = if (action != null && onButton != null) View(a).apply { setBackgroundColor(Ui.ink(0x26)) } else null
            // the texts need the longest word of the title in one piece, and a line of the text below must not be a word or two
            val need = maxOf(title.split(' ', '\u00A0').maxOf { name.paint.measureText(it) }.toInt() + px(4f), px(128f))
            return object : LinearLayout(a) {
                /** Is the button beside the texts? Null — not placed yet. */
                private var beside: Boolean? = null

                override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                    if (action != null) {
                        val room = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
                        val now = roomy && room - px(24f + 14f + 8f) - (if (line != null) px(11f) else 0) - wanted >= need
                        place(now)
                        val inset = action.paddingLeft + action.paddingRight
                        resize(action, full, (wanted - inset).toFloat(), if (now) Int.MAX_VALUE else room - px(38f) - inset, 11f)
                    }
                    super.onMeasure(widthSpec, heightSpec)
                }

                private fun place(now: Boolean) {
                    if (now == beside || action == null) return
                    beside = now
                    orientation = if (now) HORIZONTAL else VERTICAL
                    head.layoutParams = if (now) LayoutParams(0, -2, 1f) else LayoutParams(-1, -2)
                    line?.visibility = if (now) View.VISIBLE else View.GONE
                    action.layoutParams = LayoutParams(-2, -2).apply { if (!now) { marginStart = px(38f); topMargin = px(6f) } }
                }
            }.apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(60f)
                background = Ui.ripple(a, 16f)
                setPadding(px(12f), px(9f), px(if (action != null) 10f else 6f), px(9f))
                addView(head, LinearLayout.LayoutParams(-1, -2))
                if (line != null) addView(line, LinearLayout.LayoutParams(px(1f).coerceAtLeast(1), px(28f)).apply { marginEnd = px(10f) })
                if (action != null) addView(action, LinearLayout.LayoutParams(-2, -2))
                action?.setOnLongClickListener { performLongClick() }   // the help that the row may have
                setOnClickListener { onClick() }
                Haptics.onClick(this)
            }
        }
        /**
         * Before [v] is measured: its text, [wanted] px wide in the size [full], has [room] px. Make it smaller if it does not fit, but not
         * smaller than [least] sp.
         */
        fun resize(v: TextView, full: Float, wanted: Float, room: Int, least: Float) {
            val size = if (room <= 0 || wanted <= room) full else maxOf(full * room / wanted - 0.5f, Ui.sp(a, least))
            if (kotlin.math.abs(v.textSize - size) > 0.25f) v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
        }
        /**
         * Make [v] a row to tap in a vertical box. Its ripple is wider than the texts, which stay in line with those around it:
         * the box must not clip to its padding.
         */
        fun <V : View> wide(v: V, onClick: () -> Unit): V = v.apply {
            background = Ui.ripple(a, 12f)
            setPadding(px(8f), paddingTop, px(8f), paddingBottom)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { marginStart = -px(8f); marginEnd = -px(8f) }
            setOnClickListener { onClick() }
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
