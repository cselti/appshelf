package io.github.xtratter.appshelf

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors

/** Значки приложений: рисуются в маленькие картинки в фоне и хранятся в памяти (не больше ~8 МБ). */
object Icons {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val missing = HashSet<String>()
    /** Apps whose icon in the [cache] is the one that Android shows for an archived app. */
    private val archived = HashSet<String>()
    private val pending = HashSet<String>()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Значок из кэша; если его ещё нет — начинаем загрузку и позже вызываем [ready] (в главном потоке). */
    fun get(ctx: Context, pkg: String, sizePx: Int, ready: () -> Unit): Bitmap? {
        cache.get(pkg)?.let { return it }
        if (pkg in missing || !pending.add(pkg)) return null
        val app = ctx.applicationContext
        worker.execute {
            var kept = false
            val b = try {
                val d = try { app.packageManager.getApplicationIcon(pkg) } catch (e: PackageManager.NameNotFoundException) { archivedIcon(app.packageManager, pkg).also { kept = true } }
                Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).also {
                    d.setBounds(0, 0, sizePx, sizePx)
                    d.draw(Canvas(it))
                }
            } catch (e: PackageManager.NameNotFoundException) {
                null    // не установлено (режим восстановления) — нарисуем букву
            }
            main.post {
                pending.remove(pkg)
                if (b != null) cache.put(pkg, b) else missing += pkg
                if (kept && b != null) archived += pkg
                ready()
            }
        }
        return null
    }

    /** Of an archived app, Android has kept the icon and marks it. */
    private fun archivedIcon(pm: PackageManager, pkg: String): Drawable {
        if (Build.VERSION.SDK_INT < 35) throw PackageManager.NameNotFoundException(pkg)
        return pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES)).loadIcon(pm)
    }

    /** Letter on a coloured circle, for apps that are not on this phone (and while an icon is loading). */
    fun letter(ctx: Context, a: AppInfo, sizePx: Int): Bitmap {
        val ch = ListFile.initial(a.label)
        val key = "letter:$ch:${a.source.name}:$sizePx:${Ui.TEXT}"
        return cache.get(key) ?: Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).also {
            val c = Canvas(it)
            val r = sizePx / 2f
            c.drawCircle(r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.withAlpha(a.source.color, 0.45f) })
            val p = Ui.textPaint(ctx, 16f, Ui.medium, Ui.TEXT).apply { textAlign = Paint.Align.CENTER }
            c.drawText(ch, r, r - (p.ascent() + p.descent()) / 2, p)
            cache.put(key, it)
        }
    }

    /** The list of apps has changed: look again for those that were not there, and for those that are not archived any more; [stillArchived] are. */
    fun forgetMissing(stillArchived: Set<String>) {
        missing.clear()
        for (pkg in archived - stillArchived) { cache.remove(pkg); archived -= pkg }
    }
}
