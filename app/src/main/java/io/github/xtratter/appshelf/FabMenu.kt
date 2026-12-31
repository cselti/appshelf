package io.github.xtratter.appshelf

import io.github.xtratter.uikit.EdgeBlur
import io.github.xtratter.uikit.Expressive
import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The round button ≡ at the bottom right and the menu it opens: what the user does with the list. How the app looks and
 * works is in the menu ⋮. This menu is a part of the screen and not a window, so that the button itself can turn into ✕.
 */
internal class FabMenu(private val a: MainActivity, root: FrameLayout) {
    private companion object {
        const val SMALLER = 4
        /** Heights of an item, usual and in a window too low for all of them, and the space between two, dp. */
        const val ITEM = 56f
        const val LOW_ITEM = 48f
        const val SPACE = 4f
    }

    /** What the open menu covers: it looks blurred then, and neither TalkBack nor a keyboard gets there. */
    private val behind = (0 until root.childCount).map { root.getChildAt(it) }

    // TalkBack and a keyboard close the menu with ✕ or «back», they do not need the empty places that do the same
    private val scrim = Scrim().apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { close() }
        isFocusable = false
    }
    private val items = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.END
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { close() }
        isFocusable = false   // else the arrow keys may stop here and not at an item
    }
    /** Scrolls in a low window; without the delay of a usual ScrollView, which would swallow the click of a quick tap. */
    private val menu = object : ScrollView(a) {
        override fun shouldDelayChildPressedState() = false

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            // in a low window, as on a small phone in landscape, lower items: else the last one is cut off
            val n = items.childCount
            val low = View.MeasureSpec.getSize(heightSpec) < n * a.dp(ITEM) + (n - 1) * a.dp(SPACE)
            val min = a.dp(if (low) LOW_ITEM else ITEM)
            for (i in 0 until n) (items.getChildAt(i) as TextView).let { if (it.minHeight != min) it.minHeight = min }
            super.onMeasure(widthSpec, heightSpec)
        }
    }.apply {
        id = View.generateViewId()
        isVerticalScrollBarEnabled = false
        addView(items, FrameLayout.LayoutParams(-2, -2))
    }

    private val icon = MenuIcon(Ui.dp(a, 1f), Ui.onPrimaryContainer)
    private val shape = GradientDrawable().apply { setColor(Ui.mix(Ui.primaryContainer, Ui.primary, 0.25f)) }
    private val button = ImageView(a).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(icon)
        // wrapped, because Expressive.morph would turn a bare shape into a circle after a press
        background = InsetDrawable(shape, 0)
        foreground = Ui.ripple(a, 0f)
        clipToOutline = true   // the ripple follows the changing corners
        elevation = Ui.dp(a, 6f)
        accessibilityTraversalBefore = menu.id
        setOnClickListener { if (isOpen) close() else open() }
        Haptics.onClick(this)
        Help.attach(this, R.string.fab_title, R.string.h_fab)
    }

    private var isOpen = false
    private var animator: ValueAnimator? = null

    /** 0 — closed, 1 — open. All that moves depends only on it, so an animation can turn back halfway. */
    private var progress = 0f
        set(p) {
            field = p
            for (v in listOf(scrim, menu)) v.visibility = if (p > 0f) View.VISIBLE else View.INVISIBLE
            scrim.progress = p
            shape.cornerRadius = Ui.dp(a, 16f + 12f * p)
            icon.progress = p
            val n = items.childCount
            for (i in 0 until n) items.getChildAt(i).apply {
                // one after another, the one next to the button first; each takes 0.4 of the way
                val part = ((p - 0.6f * (n - 1 - i) / (n - 1)) / 0.4f).coerceIn(0f, 1f)
                alpha = part
                pivotX = width.toFloat(); pivotY = height.toFloat()
                scaleX = 0.7f + 0.3f * part; scaleY = scaleX
            }
        }

    /** The button is on the screen. */
    val visible get() = button.visibility == View.VISIBLE

    init {
        // the most important one is last: next to the button, where the thumb is
        item(R.drawable.ic_history, R.string.hi_title, R.string.h_history) { HistoryDialog.show(a) }
        item(R.drawable.ic_select, R.string.sel_start, R.string.h_sel_start) { a.startSelection() }
        item(R.drawable.ic_restore, R.string.sv_restore, R.string.h_restore) { SaveDialog.restore(a) }
        item(R.drawable.ic_save, R.string.sv_save, R.string.h_save) { SaveDialog.show(a) }
        val corner = Gravity.BOTTOM or Gravity.END
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        root.addView(menu, FrameLayout.LayoutParams(-2, -2, corner))
        root.addView(button, FrameLayout.LayoutParams(a.dp(56f), a.dp(56f), corner))
        place(0, 0, 0)
        progress = 0f
        describe()
    }

    /** The sizes are those of the FAB menu in Material 3: 56 dp high, 24 dp at the sides, 4 dp between the items. */
    private fun item(image: Int, title: Int, help: Int, action: () -> Unit) = items.addView(TextView(a).apply {
        setText(title)
        textSize = 16f
        typeface = Ui.medium
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(Ui.onPrimaryContainer)
        minHeight = a.dp(ITEM)
        setPadding(a.dp(24f), a.dp(8f), a.dp(24f), a.dp(8f))
        setCompoundDrawablesRelativeWithIntrinsicBounds(
            a.getDrawable(image)?.mutate()?.apply { setTint(Ui.onPrimaryContainer) }, null, null, null)
        compoundDrawablePadding = a.dp(8f)
        // wrapped like the button: only the colour changes while it is pressed, not the shape
        background = InsetDrawable(Expressive.pill(a, Ui.primaryContainer, 100f), 0)
        foreground = Ui.ripple(a, 100f)
        setOnClickListener { if (close()) action() }   // not twice for a double tap
        Haptics.onClick(this)
        Help.attach(this, title, help)
    }, LinearLayout.LayoutParams(-2, -2).apply { if (items.childCount > 0) topMargin = a.dp(SPACE) })

    /** Keep clear of the system bars and the camera cutout, which take this much (px) of the screen. */
    fun place(top: Int, right: Int, bottom: Int) {
        val gap = a.dp(16f)
        (button.layoutParams as FrameLayout.LayoutParams).setMargins(0, 0, right + gap, bottom + gap)
        (menu.layoutParams as FrameLayout.LayoutParams).setMargins(gap, top + a.dp(8f), right + gap, bottom + gap + a.dp(56f + 8f))
        button.requestLayout(); menu.requestLayout()
    }

    /** Show or hide the button; the menu closes with it. */
    fun update(show: Boolean) {
        if (show == visible) return
        button.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) close()
    }

    private fun open() {
        isOpen = true
        scrim.takeCopy()
        menu.scrollTo(0, items.height)   // in a low window, start at the button
        describe()
        moveTo(1f, 200)
    }

    /** False — it was not open. */
    fun close(): Boolean {
        if (!isOpen) return false
        isOpen = false
        describe()
        if (menu.hasFocus()) button.requestFocus()   // from the keyboard; an item is about to disappear
        moveTo(0f, 180)
        return true
    }

    private fun describe() {
        button.contentDescription = a.getString(if (isOpen) R.string.close else R.string.fab_title)
        for (v in behind) v.importantForAccessibility =
            if (isOpen) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        for (v in behind) (v as? ViewGroup)?.descendantFocusability =
            if (isOpen) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_BEFORE_DESCENDANTS
        // the list would keep the focus that it has; only when all are blocked, or the next one would take it
        if (isOpen) for (v in behind) v.clearFocus()
    }

    private fun moveTo(p: Float, ms: Long) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(progress, p).apply {
            duration = ms
            interpolator = DecelerateInterpolator()
            addUpdateListener { progress = it.animatedValue as Float }
            start()
        }
    }

    /**
     * Darkens the screen under the menu and, on Android 12+, blurs it. The blur is a copy of the screen, made when the menu
     * opens and then only faded in: a blur whose strength changes is computed again for every frame, and that is slow.
     */
    private inner class Scrim : View(a) {
        private val copy = if (Build.VERSION.SDK_INT >= 31) RenderNode("menu-blur") else null
        var progress = 0f
            set(p) {
                field = p
                if (p == 0f && !isOpen && Build.VERSION.SDK_INT >= 31) copy?.discardDisplayList()   // an opening menu starts at 0 too
                invalidate()
            }

        // four times smaller: under a blur it looks the same, and there is much less to compute
        private fun smaller(size: Int) = (size + SMALLER - 1) / SMALLER

        fun takeCopy() {
            if (Build.VERSION.SDK_INT < 31 || copy == null || !isHardwareAccelerated || width == 0) return
            val w = smaller(width); val h = smaller(height)
            val r = Ui.dp(a, 10f) / SMALLER
            copy.setPosition(0, 0, w, h)
            copy.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
            val c = copy.beginRecording(w, h)
            c.scale(1f / SMALLER, 1f / SMALLER)
            a.window.decorView.background?.draw(c)   // else the sharp list would show through between its rows
            for (v in behind) if (v.visibility == VISIBLE) {
                c.save()
                c.translate(v.left.toFloat(), v.top.toFloat())
                ((v as? EdgeBlur)?.getChildAt(0) ?: v).draw(c)   // its soft edges cost more blurs and cannot be seen here
                c.restore()
            }
            copy.endRecording()
        }

        /** The wheel of a mouse must not scroll the list under the menu. */
        override fun onGenericMotionEvent(e: MotionEvent) = true

        override fun onDraw(c: Canvas) {
            // the system throws the copy away when the app is left, and the window may have got another size
            if (Build.VERSION.SDK_INT >= 31 && copy != null &&
                (!copy.hasDisplayList() || copy.width != smaller(width) || copy.height != smaller(height))) takeCopy()
            if (Build.VERSION.SDK_INT >= 31 && copy != null && copy.hasDisplayList() && c.isHardwareAccelerated) {
                copy.alpha = progress
                c.save()
                c.scale(SMALLER.toFloat(), SMALLER.toFloat())
                c.drawRenderNode(copy)
                c.restore()
            }
            c.drawColor(Ui.withAlpha(0, 0.35f * progress))   // as dark as behind the windows
        }
    }

    /** Three lines that turn into a cross while [progress] goes from 0 to 1; [dp] — pixels in one dp. */
    private class MenuIcon(private val dp: Float, color: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeWidth = 2 * dp }
        var progress = 0f
            set(v) { field = v; invalidateSelf() }

        override fun draw(c: Canvas) {
            for (i in -1..1) {
                // the outer lines meet in the middle and cross there, the middle one shrinks away
                val half = 9 * dp * (if (i == 0) 1 - progress else 1f)
                c.save()
                c.translate(bounds.exactCenterX(), bounds.exactCenterY() + 5 * dp * i * (1 - progress))
                c.rotate(45f * i * progress)
                c.drawLine(-half, 0f, half, 0f, paint)
                c.restore()
            }
        }

        override fun getIntrinsicWidth() = (24 * dp).toInt()
        override fun getIntrinsicHeight() = intrinsicWidth
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
