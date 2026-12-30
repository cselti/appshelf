package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Help
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** The user's rating on the screen: the short form for a list row and the stars to tap in the app card. */
internal object Stars {
    private const val STAR = "★"
    /** Touch area of a star to tap, dp. */
    private const val AREA = 44f
    /** The empty part of this area before the star, dp. */
    const val EDGE = 12f

    /** Gold; darker in the light theme, or it would be lost on the background. */
    val gold get() = if (Ui.light) 0xFFCC8000.toInt() else 0xFFFFC107.toInt()

    /** [n] stars in a row. */
    fun row(n: Int) = STAR.repeat(n)

    /** «★4» for a list row. */
    fun short(rate: Int) = STAR + rate

    /** Five stars that show the rating of the app [pkg]. A tap saves another one at once; a tap on the present one removes it. */
    fun picker(a: MainActivity, pkg: String) = object : LinearLayout(a) {
        /** With little room the touch areas get narrower than [AREA], the stars do not. */
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val room = MeasureSpec.getSize(widthMeasureSpec)
            val star = (getChildAt(0) as TextView).paint.measureText(STAR)
            // a narrower area has less than [EDGE] before its star: all are moved to the right by the rest, and must still fit
            val area = minOf(a.dp(AREA).toFloat(), (room - a.dp(EDGE) - star / 2) / (Reviews.MAX_RATE - 0.5f))
            translationX = (a.dp(EDGE) - (area - star) / 2).coerceAtLeast(0f)
            super.onMeasure(MeasureSpec.makeMeasureSpec((area * Reviews.MAX_RATE).toInt(), MeasureSpec.EXACTLY), heightMeasureSpec)
        }
    }.apply {
        // what the user sees: a sync may have changed the stored one meanwhile
        var shown = 0
        fun show() {
            shown = ReviewStore.book(a).rate(pkg)
            for (i in 0 until childCount) (getChildAt(i) as TextView).apply {
                setTextColor(if (i < shown) gold else Ui.ink(0x33))
                isSelected = i + 1 == shown
            }
        }
        for (i in 1..Reviews.MAX_RATE) addView(TextView(a).apply {
            text = STAR
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26f)   // not in sp: with a large font it would not fit
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = Ui.ripple(a, 100f)
            contentDescription = a.getString(R.string.rt_n, i, Reviews.MAX_RATE)
            Help.attach(this, R.string.rt_title, R.string.h_rate)
            setOnClickListener {
                if (!ReviewStore.setRate(a, pkg, if (shown == i) 0 else i)) NoteDialog.notSaved(a)
                show()
                a.refresh()
            }
        }, LinearLayout.LayoutParams(0, a.dp(AREA), 1f))
        show()
    }
}
