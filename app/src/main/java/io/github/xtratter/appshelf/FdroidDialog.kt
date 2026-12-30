package io.github.xtratter.appshelf

import android.app.AlertDialog
import android.widget.Toast
import io.github.xtratter.uikit.Haptics
import java.io.IOException

/**
 * Getting the table of F-Droid's categories, from the window «Suggested tags»: what it is and what is downloaded, then
 * the download. Nothing is requested before the user has tapped the button of this window.
 */
object FdroidDialog {
    /** The text of the line in the window «Suggested tags»; null — every app has tags, the table would change nothing. */
    fun line(a: MainActivity): String? {
        val apps = a.installed?.takeIf { a.restore == null } ?: return null
        val book = TagStore.book(a)
        if (a.visible(apps).none { book.of(it.pkg).isEmpty() }) return null
        return if (FdroidCategories.table(a).isEmpty()) a.getString(R.string.fd_item) else a.getString(R.string.fd_item_have, FdroidCategories.day(a))
    }

    fun open(a: MainActivity) {
        val have = FdroidCategories.table(a)
        val text = a.getString(R.string.fd_text) + if (have.isEmpty()) "" else "\n\n" + a.getString(R.string.fd_have, FdroidCategories.day(a), have.size)
        val b = AlertDialog.Builder(a).setTitle(R.string.fd_title).setMessage(text)
            .setPositiveButton(if (have.isEmpty()) R.string.fd_go else R.string.fd_update) { _, _ -> download(a) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> back(a) }
        if (have.isNotEmpty()) b.setNeutralButton(R.string.fd_remove) { _, _ ->
            FdroidCategories.remove(a)
            a.refresh()
            back(a)
        }
        b.show().also { Ui.glassDialog(it) }
    }

    private fun back(a: MainActivity) = SuggestDialog.show(a) { TagDialogs.manage(a) }

    private fun download(a: MainActivity) {
        Toast.makeText(a, R.string.fd_loading, Toast.LENGTH_SHORT).show()
        val app = a.applicationContext
        Thread({
            val result = runCatching { FdroidCategories.download(app) }
            a.runOnUiThread {
                val host = liveHost(a) ?: return@runOnUiThread
                val e = result.exceptionOrNull()
                if (e == null) {
                    val text = if (result.getOrDefault(false)) host.getString(R.string.fd_done, FdroidCategories.day(host), FdroidCategories.table(host).size)
                    else host.getString(R.string.fd_same)
                    Toast.makeText(host, text, Toast.LENGTH_LONG).show()
                    host.refresh()
                    back(host)
                } else {
                    Haptics.play(Haptics.Kind.ERROR)
                    AlertDialog.Builder(host).setTitle(R.string.fd_title).setMessage(host.getString(R.string.fd_failed, reason(host, e)))
                        .setPositiveButton(android.R.string.ok, null)
                        .show().also { Ui.glassDialog(it) }
                }
            }
        }, "fdroid-table").start()
    }

    private fun reason(a: MainActivity, e: Throwable): String = when (e) {
        is WebDav.HttpError -> e.message.orEmpty()
        is IllegalArgumentException -> a.getString(R.string.fd_err_table)
        is IOException -> a.getString(R.string.pl_err_network)
        else -> a.getString(R.string.fd_err_table)
    }
}
