package io.github.xtratter.appshelf

import android.accounts.AccountManager
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import io.github.xtratter.uikit.Haptics
import java.io.IOException

/**
 * Asking Google Play for the categories of apps, from the window «Suggested tags»: what will be sent, the choice of the
 * account, the progress and the result. Nothing is sent before the user has read the first window and tapped «Ask».
 */
object PlayDialog {
    /** The progress window and the screen it is on. The run does not belong to a screen: it survives rotation ([attach]). */
    private var window: AlertDialog? = null
    private var host: MainActivity? = null

    /**
     * The text of the line in the window «Suggested tags»; null — there is nothing to ask about, nothing going on and no
     * account to sign out of.
     */
    fun line(a: MainActivity): String? {
        if (a.restore != null) return null
        PlayCategories.job?.takeIf { !it.ended }?.let { return a.getString(R.string.pl_running, it.asked, it.total) }
        val n = PlayCategories.askable(a).size
        return if (n > 0) a.getString(R.string.pl_item, n) else if (PlayAccount(a).name.isNotEmpty()) a.getString(R.string.pl_item_account) else null
    }

    fun open(a: MainActivity) {
        val running = PlayCategories.job?.takeIf { !it.ended }
        if (running != null) progress(a, running) else ask(a)
    }

    /** What will happen, before anything does. With nothing to ask about, only the account and how to sign out. */
    private fun ask(a: MainActivity) {
        val n = PlayCategories.askable(a).size
        val name = PlayAccount(a).name
        if (n == 0 && name.isEmpty()) return back(a)
        val text = (if (n > 0) a.getString(R.string.pl_text, n) else a.getString(R.string.pl_nothing)) +
            if (name.isEmpty()) "" else "\n\n" + a.getString(R.string.pl_account, name)
        val b = AlertDialog.Builder(a).setTitle(R.string.pl_title).setMessage(text)
            .setNegativeButton(if (n > 0) android.R.string.cancel else R.string.close) { _, _ -> back(a) }
        if (n > 0) b.setPositiveButton(R.string.pl_go) { _, _ -> start(a) }
        if (name.isNotEmpty()) b.setNeutralButton(R.string.pl_sign_out) { _, _ ->
            PlayCategories.signOut(a)
            Toast.makeText(a, R.string.pl_signed_out, Toast.LENGTH_LONG).show()
            back(a)
        }
        b.show().also { Ui.glassDialog(it) }
    }

    private fun back(a: MainActivity) { if (a.restore == null) SuggestDialog.again(a) }

    private fun start(a: MainActivity) {
        if (PlayAccount(a).name.isNotEmpty()) return run(a)
        if (!PlayAccount.possible(a)) return message(a, a.getString(R.string.pl_no_accounts))
        try {
            @Suppress("DEPRECATION")
            a.startActivityForResult(PlayAccount.pickerIntent(), MainActivity.REQ_PLAY_ACCOUNT)
        } catch (e: ActivityNotFoundException) {
            message(a, a.getString(R.string.pl_no_accounts))
        }
    }

    /** From [MainActivity.onActivityResult]: the account was chosen, or Google's own question was answered. False — not ours. */
    fun result(a: MainActivity, request: Int, result: Int, data: Intent?): Boolean {
        when (request) {
            MainActivity.REQ_PLAY_ACCOUNT -> {
                val name = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
                if (result == Activity.RESULT_OK && !name.isNullOrEmpty()) {
                    PlayAccount(a).choose(name)
                    run(a)
                }
            }
            MainActivity.REQ_PLAY_APPROVAL -> if (result == Activity.RESULT_OK) run(a)
            else -> return false
        }
        return true
    }

    /** The screen may have been made anew behind the picker: then its list of apps is not there yet. */
    private fun run(a: MainActivity) = a.whenLoaded {
        val pkgs = PlayCategories.askable(a).map { it.pkg }
        if (pkgs.isEmpty()) back(a) else progress(a, PlayCategories.start(a, pkgs))
    }

    private fun text(a: MainActivity, job: PlayCategories.Job) = a.getString(R.string.pl_progress, job.asked, job.total) +
        if (job.waiting > 0) "\n\n" + a.getString(R.string.pl_waiting, job.waiting) else ""

    private fun progress(a: MainActivity, job: PlayCategories.Job) {
        close()
        host = a
        window = AlertDialog.Builder(a).setTitle(R.string.pl_title).setMessage(text(a, job)).setCancelable(false)
            // the run ends before its next request; what was answered so far is kept
            .setNegativeButton(R.string.pl_stop) { _, _ -> job.stop = true }
            .show().also { Ui.glassDialog(it) }
        job.watcher = { update(job) }
        if (job.ended) update(job)
    }

    private fun update(job: PlayCategories.Job) {
        val a = host
        if (!job.ended) {
            if (a != null) window?.setMessage(text(a, job))
            return
        }
        // only who is still waiting in front of this window is taken on to the suggestions
        val waiting = window?.isShowing == true
        close()
        (a?.let { liveHost(it) } ?: MainActivity.current?.get()?.takeIf { !it.isDestroyed })?.let { ended(it, job, waiting) }
    }

    private fun close() {
        runCatching { window?.dismiss() }
        window = null; host = null
    }

    /** The screen [a] is in front: show the progress of a run that was started on another one, or how it ended meanwhile. */
    fun attach(a: MainActivity) {
        val job = PlayCategories.job ?: return
        if (job.ended) ended(a, job, waiting = false)
        else if (!job.stop && (host !== a || window?.isShowing != true)) progress(a, job)
    }

    /** The screen [a] is closing: its window closes with it, the run goes on. */
    fun detach(a: MainActivity) { if (host === a) close() }

    private fun ended(a: MainActivity, job: PlayCategories.Job, waiting: Boolean) {
        if (job.reported) return
        job.reported = true
        a.refresh()
        val e = job.error
        when {
            // Google's own window: the user allows AppShelf to use the account, or not
            e is ApprovalNeeded -> try {
                // as a task of its own it would answer «cancelled» at once, and nothing would go on after the user agrees
                e.intent.flags = e.intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
                @Suppress("DEPRECATION")
                a.startActivityForResult(e.intent, MainActivity.REQ_PLAY_APPROVAL)
            } catch (x: ActivityNotFoundException) {
                message(a, a.getString(R.string.pl_failed, a.getString(R.string.pl_err_token)))
            }
            e != null -> {
                Haptics.play(Haptics.Kind.ERROR)
                val kept = if (job.done > 0) "\n\n" + a.getString(R.string.pl_kept, job.done) else ""
                message(a, a.getString(R.string.pl_failed, reason(a, e)) + kept) { if (job.done > 0 && waiting) back(a) }
            }
            else -> {
                if (job.asked > 0) Toast.makeText(a, a.getString(R.string.pl_done, job.found, job.asked), Toast.LENGTH_LONG).show()
                if (waiting && !job.stop) back(a)
            }
        }
    }

    /** Why it failed, for the screen. The build renames the classes of the app, so their names would mean nothing. */
    private fun reason(a: MainActivity, e: Exception): String = when (e) {
        is PlayException -> when (e.kind) {
            PlayException.Kind.SERVER -> e.message.orEmpty()
            PlayException.Kind.EMPTY -> a.getString(R.string.pl_err_empty)
            PlayException.Kind.REFUSED -> a.getString(R.string.pl_err_refused)
            PlayException.Kind.NOT_REGISTERED, PlayException.Kind.NO_PROFILE -> a.getString(R.string.pl_err_register)
            PlayException.Kind.NO_CATEGORIES -> a.getString(R.string.pl_err_no_categories)
        } + if (e.code != 0) " (HTTP ${e.code})" else ""
        is ProtoException -> a.getString(R.string.pl_err_reply)
        is TokenMissing -> a.getString(R.string.pl_err_token)
        is NotSaved -> a.getString(R.string.err_not_saved)
        is IOException -> a.getString(R.string.pl_err_network)
        else -> a.getString(R.string.pl_err_token)
    }

    private fun message(a: MainActivity, text: String, then: () -> Unit = {}) {
        AlertDialog.Builder(a).setTitle(R.string.pl_title).setMessage(text)
            .setPositiveButton(android.R.string.ok) { _, _ -> then() }
            .show().also { Ui.glassDialog(it) }
    }
}
