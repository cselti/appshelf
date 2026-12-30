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
    /** The text of the line in the window «Suggested tags»; null — there is nothing to ask about and nothing going on. */
    fun line(a: MainActivity): String? {
        PlayCategories.job?.takeIf { !it.ended }?.let { return a.getString(R.string.pl_running, it.done, it.total) }
        val n = PlayCategories.askable(a).size
        return if (n > 0) a.getString(R.string.pl_item, n) else null
    }

    fun open(a: MainActivity) {
        val running = PlayCategories.job?.takeIf { !it.ended }
        if (running != null) progress(a, running) else ask(a)
    }

    /** What will happen, before anything does. */
    private fun ask(a: MainActivity) {
        val n = PlayCategories.askable(a).size
        if (n == 0) return
        val account = PlayAccount(a)
        val text = a.getString(R.string.pl_text, n) + if (account.name.isEmpty()) "" else "\n\n" + a.getString(R.string.pl_account, account.name)
        val b = AlertDialog.Builder(a).setTitle(R.string.pl_title).setMessage(text)
            .setPositiveButton(R.string.pl_go) { _, _ -> start(a) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> back(a) }
        if (account.name.isNotEmpty()) b.setNeutralButton(R.string.pl_sign_out) { _, _ ->
            account.signOut()
            Toast.makeText(a, R.string.pl_signed_out, Toast.LENGTH_LONG).show()
        }
        b.show().also { Ui.glassDialog(it) }
    }

    private fun back(a: MainActivity) = SuggestDialog.show(a) { TagDialogs.manage(a) }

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

    private fun run(a: MainActivity) {
        val pkgs = PlayCategories.askable(a).map { it.pkg }
        if (pkgs.isNotEmpty()) progress(a, PlayCategories.start(a, pkgs))
    }

    private fun progress(a: MainActivity, job: PlayCategories.Job) {
        fun text() = a.getString(R.string.pl_progress, job.done, job.total) +
            if (job.waiting > 0) "\n\n" + a.getString(R.string.pl_waiting, job.waiting) else ""
        val dialog = AlertDialog.Builder(a).setTitle(R.string.pl_title).setMessage(text()).setCancelable(false)
            // the run ends before its next request; what was answered so far is kept
            .setNegativeButton(R.string.pl_stop) { _, _ -> job.stop = true }
            .show().also { Ui.glassDialog(it) }
        job.watcher = {
            if (!job.ended) dialog.setMessage(text()) else {
                job.watcher = null
                if (dialog.isShowing && !a.isDestroyed) dialog.dismiss()
                liveHost(a)?.let { ended(it, job) }
            }
        }
        if (job.ended) job.watcher?.invoke()
    }

    private fun ended(a: MainActivity, job: PlayCategories.Job) {
        a.refresh()
        val e = job.error
        when {
            // Google's own window: the user allows AppShelf to use the account, or not
            e is ApprovalNeeded -> try {
                @Suppress("DEPRECATION")
                a.startActivityForResult(e.intent, MainActivity.REQ_PLAY_APPROVAL)
            } catch (x: ActivityNotFoundException) {
                message(a, a.getString(R.string.pl_failed, a.getString(R.string.pl_err_token)))
            }
            e != null -> {
                Haptics.play(Haptics.Kind.ERROR)
                val kept = if (job.done > 0) "\n\n" + a.getString(R.string.pl_kept, job.done) else ""
                message(a, a.getString(R.string.pl_failed, reason(a, e)) + kept) { if (job.done > 0) back(a) }
            }
            else -> {
                Toast.makeText(a, a.getString(R.string.pl_done, job.found, job.done), Toast.LENGTH_LONG).show()
                back(a)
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
        is IOException -> a.getString(R.string.pl_err_network)
        else -> a.getString(R.string.pl_err_token)
    }

    private fun message(a: MainActivity, text: String, then: () -> Unit = {}) {
        AlertDialog.Builder(a).setTitle(R.string.pl_title).setMessage(text)
            .setPositiveButton(android.R.string.ok) { _, _ -> then() }
            .show().also { Ui.glassDialog(it) }
    }
}
