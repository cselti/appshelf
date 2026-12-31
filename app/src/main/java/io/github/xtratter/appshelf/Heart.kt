package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout

/** The mark «favourite» on the screen: a heart, because the stars are the rating. It is filled if the app has the mark. */
internal object Heart {
    /** Pink, readable on rows (also selected ones) and windows of all themes. */
    val color get() = if (Ui.light) 0xFFD81B60.toInt() else 0xFFFF7597.toInt()

    private fun icon(ctx: Context, filled: Boolean, tint: Int): Drawable =
        ctx.getDrawable(if (filled) R.drawable.ic_heart else R.drawable.ic_heart_outline)!!.mutate().apply { setTint(tint) }

    /**
     * Make [button] of the app card, an icon and its text (see [DialogKit.tile] and [DialogKit.line]), the heart of the app
     * [pkg]: a tap marks the app at once or removes the mark, and the card stays open. It is filled if the app has the mark, and keeps
     * the colour of the icons next to it. TalkBack reads it as a tick box.
     */
    fun toggle(a: MainActivity, pkg: String, button: LinearLayout) {
        val image = button.getChildAt(0) as ImageView
        // what the user sees: a sync may have changed the stored one meanwhile
        var on = false
        fun show() {
            on = ReviewStore.book(a).favorite(pkg)
            image.setImageResource(if (on) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        }
        show()
        button.setOnClickListener {
            if (!ReviewStore.setFavorite(a, listOf(pkg), !on)) NoteDialog.notSaved(a)
            show()
            a.refresh()
        }
        button.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = CheckBox::class.java.name
                info.isCheckable = true
                info.isChecked = on
            }
            override fun onInitializeAccessibilityEvent(host: View, event: AccessibilityEvent) {
                super.onInitializeAccessibilityEvent(host, event)
                event.className = CheckBox::class.java.name
                event.isChecked = on
            }
        }
    }

    /** The heart in the selection bar, for the apps that [selected] returns: marks all of them, or removes the mark if all have it. */
    fun button(a: MainActivity, selected: () -> Set<String>) = ImageView(a).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(0, a.dp(8f), 0, a.dp(8f))
        background = Ui.pill(a, Ui.withAlpha(Ui.primary, 0.12f), Ui.withAlpha(Ui.primary, 0.35f))   // like the buttons next to it
        foreground = Ui.ripple(a, 100f)
        setOnClickListener {
            val pkgs = selected()
            if (!ReviewStore.setFavorite(a, pkgs, !all(a, pkgs))) NoteDialog.notSaved(a)
            a.refresh()
        }
        Haptics.onClick(this)
    }

    /** Show on the [button] what a tap will do with the apps [pkgs]. */
    fun update(a: MainActivity, button: ImageView, pkgs: Set<String>) {
        val on = all(a, pkgs)
        val text = a.getString(if (on) R.string.fv_remove else R.string.fv_add)
        button.setImageDrawable(icon(a, on, if (on) color else Ui.primary))
        button.contentDescription = text
        Help.attach(button, text, a.getString(R.string.h_sel_favorite))
    }

    private fun all(a: MainActivity, pkgs: Set<String>) = ReviewStore.book(a).let { b -> pkgs.all { b.favorite(it) } }
}
