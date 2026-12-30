package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.CheckBox
import android.widget.ImageView

/** The mark «favourite» on the screen: a heart, because the stars are the rating. It is filled if the app has the mark. */
internal object Heart {
    /** Touch area of the heart in the app card and the empty part of it around the picture, dp. */
    const val AREA = 44f
    const val EDGE = 10f

    /** Pink, readable on rows (also selected ones) and windows of all themes. */
    val color get() = if (Ui.light) 0xFFD81B60.toInt() else 0xFFFF7597.toInt()

    private fun icon(ctx: Context, filled: Boolean, tint: Int): Drawable =
        ctx.getDrawable(if (filled) R.drawable.ic_heart else R.drawable.ic_heart_outline)!!.mutate().apply { setTint(tint) }

    /** The heart in the app card. A tap marks the app [pkg] at once or removes the mark. TalkBack reads it as a tick box. */
    fun toggle(a: MainActivity, pkg: String) = CheckBox(a).apply {
        buttonDrawable = InsetDrawable(StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), icon(a, true, color))
            addState(intArrayOf(), icon(a, false, Ui.TEXT2))
        }, a.dp(EDGE))
        background = Ui.ripple(a, 100f)
        contentDescription = a.getString(R.string.fv_title)
        isChecked = ReviewStore.book(a).favorite(pkg)
        Help.attach(this, R.string.fv_title, R.string.h_favorite)
        setOnClickListener {
            if (!ReviewStore.setFavorite(a, listOf(pkg), isChecked)) {
                NoteDialog.notSaved(a)
                isChecked = ReviewStore.book(a).favorite(pkg)
            }
            a.refresh()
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
