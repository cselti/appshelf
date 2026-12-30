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
    /** The window shown while the table is downloaded; null — it was closed, or nothing is downloaded ([loading]). */
    private var window: AlertDialog? = null
    private var host: MainActivity? = null
    private var loading = false

    /**
     * The text of the line in the window «Suggested tags»; null — there is no table, and as every app has tags it would
     * change nothing. A table that is here can always be updated and removed.
     */
    fun line(a: MainActivity): String? {
        val apps = a.installed?.takeIf { a.restore == null } ?: return null
        if (loading) return a.getString(R.string.fd_loading)
        val book = TagStore.book(a)
        if (FdroidCategories.table(a).isEmpty() && a.visible(apps).none { book.of(it.pkg).isEmpty() }) return null
        return if (FdroidCategories.table(a).isEmpty()) a.getString(R.string.fd_item) else a.getString(R.string.fd_item_have, FdroidCategories.day(a))
    }

    fun open(a: MainActivity) {
        if (loading) return wait(a)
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

    private fun back(a: MainActivity) { if (a.restore == null) SuggestDialog.again(a) }

    /** Closing this window does not stop the download, it only sends it to the background. */
    private fun wait(a: MainActivity) {
        close()
        host = a
        window = AlertDialog.Builder(a).setTitle(R.string.fd_title).setMessage(R.string.fd_loading)
            .setNegativeButton(R.string.close, null)
            .show().also { Ui.glassDialog(it) }
    }

    private fun close() {
        runCatching { window?.dismiss() }
        window = null; host = null
    }

    /** The screen [a] is closing: its window closes with it, the download goes on. */
    fun detach(a: MainActivity) { if (host === a) close() }

    private fun download(a: MainActivity) {
        loading = true
        wait(a)
        val app = a.applicationContext
        Thread({
            val result = runCatching { FdroidCategories.download(app) }
            a.runOnUiThread {
                loading = false
                // only who is still waiting in front of this window gets another one; else a short message is enough
                val waiting = window?.isShowing == true
                close()
                val host = liveHost(a) ?: return@runOnUiThread
                host.refresh()
                val e = result.exceptionOrNull()
                val text = when {
                    e != null -> host.getString(R.string.fd_failed, reason(host, e))
                    result.getOrDefault(false) -> host.getString(R.string.fd_done, FdroidCategories.day(host), FdroidCategories.table(host).size)
                    else -> host.getString(R.string.fd_same)
                }
                if (e != null) Haptics.play(Haptics.Kind.ERROR)
                if (e != null && waiting) AlertDialog.Builder(host).setTitle(R.string.fd_title).setMessage(text)
                    .setPositiveButton(android.R.string.ok, null)
                    .show().also { Ui.glassDialog(it) }
                else Toast.makeText(host, text, Toast.LENGTH_LONG).show()
                if (e == null && waiting) back(host)
            }
        }, "fdroid-table").start()
    }

    private fun reason(a: MainActivity, e: Throwable): String = when (e) {
        is WebDav.HttpError -> e.message.orEmpty()
        is IllegalArgumentException -> a.getString(R.string.fd_err_table)
        is NotSaved -> a.getString(R.string.err_not_saved)
        is IOException -> a.getString(R.string.pl_err_network)
        else -> a.getString(R.string.fd_err_table)
    }
}
