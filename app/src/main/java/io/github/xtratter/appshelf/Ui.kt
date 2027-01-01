package io.github.xtratter.appshelf

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.TextPaint
import android.text.format.Formatter
import android.view.View
import android.view.Window
import android.view.WindowInsetsController
import android.widget.TextView
import io.github.xtratter.uikit.M3
import io.github.xtratter.uikit.M3Background
import io.github.xtratter.uikit.M3Dialog
import io.github.xtratter.uikit.M3Surface

/**
 * Цвета, шрифты и оформление AppShelf. Сам Material 3 Expressive (схема цветов, поверхности, окна) — в общем
 * наборе android-ui-kit ([M3]); здесь — темы AppShelf поверх него и короткие имена для остального кода.
 */
object Ui {
    /** Material 3 Expressive: тональные поверхности, крупные формы. */
    const val EXPRESSIVE = true
    /** Высота кнопок: крупнее в Expressive — по исследованию Google по ним быстрее попадают. */
    val buttonDp get() = if (EXPRESSIVE) 52f else 44f

    val primary get() = M3.primary
    val secondary get() = M3.secondary
    val tertiary get() = M3.tertiary
    val base get() = M3.base
    val light get() = M3.light
    val amoled get() = M3.amoled
    val aurora get() = M3.aurora
    val auroraColors get() = M3.auroraColors
    val auroraStrength get() = M3.auroraStrength
    val translucent get() = M3.translucent
    val primaryContainer get() = M3.primaryContainer
    val onPrimaryContainer get() = M3.onPrimaryContainer
    val secondaryContainer get() = M3.secondaryContainer
    val onSecondaryContainer get() = M3.onSecondaryContainer
    val surfaceContainer get() = M3.surfaceContainer
    val surfaceContainerHigh get() = M3.surfaceContainerHigh
    val TEXT get() = M3.TEXT
    val TEXT2 get() = M3.TEXT2
    val TEXT3 get() = M3.TEXT3
    val ON_ACCENT get() = M3.ON_ACCENT
    val WARN get() = M3.WARN
    val HOT get() = M3.HOT
    val OK get() = M3.OK
    val TRACK get() = M3.TRACK
    val card get() = M3.card
    val dialogBlur get() = M3.dialogBlur
    val dialogSolid get() = M3.dialogSolid
    val surface get() = M3.surface
    val hintFill get() = M3.hintFill
    val hintText get() = M3.hintText
    fun ink(alpha: Int) = M3.ink(alpha)

    // The main card. Its colours keep small texts readable (a contrast of at least 4.5:1): TEXT2, TEXT3 and WARN are for the
    // plain surfaces, and in the dark themes primaryContainer is too light for any text but white.
    val heroCard get() = if (light) primaryContainer
        else mix(base, primary, 0.24f).let { if (translucent) withAlpha(it, Color.alpha(primaryContainer) / 255f) else it }
    val onHero get() = onPrimaryContainer
    val onHero2 get() = withAlpha(onPrimaryContainer, 0.8f)
    val heroWarn get() = if (light) mix(WARN, 0xFF000000.toInt(), 0.35f) else WARN

    val medium: Typeface get() = M3.medium
    val bold: Typeface get() = M3.bold
    val heavy: Typeface get() = M3.heavy
    val regular: Typeface get() = M3.regular

    /** Какая тема AppShelf применена сейчас (null — ещё никакая). */
    var theme: Theme? = null; private set

    private fun mode(t: Theme) = when (t) {
        Theme.SYSTEM -> M3.Mode.SYSTEM
        Theme.LIGHT -> M3.Mode.LIGHT
        Theme.STANDARD -> M3.Mode.DARK
        Theme.GRAPHITE -> M3.Mode.GRAPHITE
        Theme.AMOLED -> M3.Mode.AMOLED
    }

    fun init(ctx: Context) {
        if (theme == null) apply(ctx, Prefs(ctx).theme())
    }

    /** Тема [t] с учётом системного тёмного режима (для [Theme.SYSTEM]). */
    fun resolve(ctx: Context, t: Theme): Theme = when (M3.resolve(ctx, mode(t))) {
        M3.Mode.LIGHT -> Theme.LIGHT
        M3.Mode.GRAPHITE -> Theme.GRAPHITE
        M3.Mode.AMOLED -> Theme.AMOLED
        else -> Theme.STANDARD
    }

    fun isCurrent(ctx: Context, t: Theme) = theme == t && M3.isCurrent(ctx, mode(t), Prefs(ctx).translucent)

    fun apply(ctx: Context, t: Theme) {
        theme = t
        M3.apply(ctx, mode(t), Prefs(ctx).translucent)
    }

    /** Версия для строки списка: «1.12.1», длинные хвосты («-beta (123)», хеши) обрезаются до 14 знаков. */
    fun versionShort(v: String): String {
        val t = v.trim().removePrefix("v")
        return if (t.length <= 14) t else t.take(13) + "…"
    }

    /** Texts of [apkSize] by size, in the language [sizesIn]: every redraw of the list asks for all of them, and making one is slow. */
    private val sizes = HashMap<Long, String>()
    private var sizesIn: java.util.Locale? = null

    /** The size of the APK files of [a] as text («152 MB»); empty if it is not known. Main thread only. */
    fun apkSize(ctx: Context, a: AppInfo): String {
        if (a.size <= 0) return ""
        val locale = ctx.resources.configuration.locales[0]
        if (locale != sizesIn) { sizes.clear(); sizesIn = locale }
        return sizes.getOrPut(a.size) { Formatter.formatShortFileSize(ctx, a.size) }
    }

    fun withAlpha(color: Int, a: Float) = M3.withAlpha(color, a)
    fun mix(a: Int, b: Int, t: Float) = M3.mix(a, b, t)
    fun dp(ctx: Context, v: Float) = M3.dp(ctx, v)
    fun sp(ctx: Context, v: Float) = M3.sp(ctx, v)
    fun textPaint(ctx: Context, sizeSp: Float, face: Typeface = regular, color: Int = TEXT) = M3.textPaint(ctx, sizeSp, face, color)
    fun ellipsize(p: Paint, s: String, width: Float) = M3.ellipsize(p, s, width)
    fun ripple(ctx: Context, radiusDp: Float, insetH: Float = 0f, insetV: Float = 0f) = M3.ripple(ctx, radiusDp, insetH, insetV)
    fun pill(ctx: Context, fill: Int, stroke: Int = 0, radiusDp: Float = 100f) = M3.pill(ctx, fill, stroke, radiusDp)

    val openDialogs get() = M3Dialog.count
    fun forgetDialogs() = M3Dialog.forget()
    var onDialogsClosed: (() -> Unit)?
        get() = M3Dialog.onAllClosed
        set(v) { M3Dialog.onAllClosed = v }

    /**
     * The window of a whole screen, the main one or a page: the background of the theme, drawn behind the system bars, whose icons are dark in
     * the light theme.
     */
    @Suppress("DEPRECATION")
    fun screen(w: Window) {
        w.setBackgroundDrawable(if (aurora) AuroraDrawable() else ColorDrawable(base))
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false)
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            // of the decor view, which this makes if need be: the window has no controller before
            w.decorView.windowInsetsController?.setSystemBarsAppearance(if (this.light) light else 0, light)
        } else w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            (if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        if (Build.VERSION.SDK_INT >= 29) {
            w.isNavigationBarContrastEnforced = false
            w.isStatusBarContrastEnforced = false
        }
    }

    /** Оформить окно: тональный фон, размытие экрана позади (Android 12+), щелчки, мягкие края. */
    fun glassDialog(d: AlertDialog) = M3Dialog.style(d)

    /** For a window [d] whose texts stand on the window itself: where Android cannot blur what is behind it, that must not show through them. */
    fun opaqueWithoutBlur(d: AlertDialog) {
        if (!M3Dialog.blurAvailable(d)) d.window?.setBackgroundDrawable(pill(d.context, surfaceContainerHigh or 0xFF000000.toInt(), radiusDp = 28f))
    }

    /**
     * Show [full] in the one-line auto-sized [v], or only [short] if [full] does not fit even in the smallest size (large
     * font, narrow screen): otherwise its end, with the number, would be cut off.
     */
    fun fitText(v: TextView, full: String, short: String) {
        fun show() {
            val smallest = TextPaint(v.paint).apply { textSize = v.autoSizeMinTextSize.toFloat() }.measureText(full)
            v.text = if (smallest <= v.width - v.paddingLeft - v.paddingRight) full else short
        }
        v.contentDescription = full
        // a button beside it may have just come or gone: until the next layout the width is the old one
        if (v.width > 0 && !v.parent.isLayoutRequested) return show()
        v.text = full
        v.requestLayout()   // so that the listener is called even if the width stays the same
        v.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(view: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (r <= l) return
                v.removeOnLayoutChangeListener(this)
                v.post { show() }   // the text must not change during the layout
            }
        })
    }
}

/** Поверхность карточек, панелей и окон — из набора ([M3Surface]). */
typealias GlassDrawable = M3Surface
/** Фон окна с мягкими цветными пятнами — из набора ([M3Background]). */
typealias AuroraDrawable = M3Background
