package io.github.xtratter.appshelf

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.IOException

/**
 * What Google Play has answered about the categories of apps (files/play-categories.json), and the work of asking it.
 * Nothing here runs by itself: [start] is called only after the user has read what is sent and tapped «Ask».
 */
object PlayCategories {
    /** Between requests for single apps, milliseconds. */
    private const val PAUSE = 150L
    /** The same after Play has asked to slow down once in the run. */
    private const val PAUSE_SLOW = 1_000L

    private var answers: Map<String, String>? = null

    private fun file(ctx: Context) = File(ctx.filesDir, "play-categories.json")

    @Synchronized
    fun answers(ctx: Context): Map<String, String> = answers ?: runCatching {
        PlayCategory.parse(file(ctx).takeIf { it.exists() }?.readText().orEmpty())
    }.getOrDefault(emptyMap()).also { answers = it }

    @Synchronized
    private fun add(ctx: Context, more: Map<String, String>): Boolean {
        val all = answers(ctx) + more
        if (!writeSafely(file(ctx), PlayCategory.write(all))) return false
        answers = all
        return true
    }

    /**
     * Forget the account, the registration of the phone and the answers «nothing»: with another account Play may know
     * those apps. The other answers stay.
     */
    @Synchronized
    fun signOut(ctx: Context) {
        PlayAccount(ctx).signOut()
        val rest = answers(ctx).filterValues { it.isNotEmpty() }
        if (writeSafely(file(ctx), PlayCategory.write(rest))) answers = rest
    }

    /** The apps to ask about now ([PlayCategory.askable]): of this phone, so none while a saved list is open. */
    fun askable(a: MainActivity): List<AppInfo> {
        val apps = a.installed?.takeIf { a.restore == null } ?: return emptyList()
        return PlayCategory.askable(a.visible(apps), TagStore.book(a), answers(a))
    }

    /** One run of asking. The numbers change on the worker thread; [watcher] is called on the main thread after a change. */
    class Job(val total: Int) {
        /** Apps asked about so far. */
        @Volatile var asked = 0
        /** Answers that are saved, and those of them with a category. */
        @Volatile var done = 0
        @Volatile var found = 0
        /** Set by the user: stop before the next request. What was answered so far is kept. */
        @Volatile var stop = false
        @Volatile var ended = false
        @Volatile var error: Exception? = null
        /** Seconds left of a wait that Play asked for; 0 — not waiting. */
        @Volatile var waiting = 0
        /** Has the user been told how it ended? Only for the main thread. */
        var reported = false
        var watcher: (() -> Unit)? = null
    }

    @Volatile var job: Job? = null
        private set

    /** Ask Google Play about the packages [pkgs]; if a run is going on, that one is returned. */
    fun start(ctx: Context, pkgs: List<String>): Job {
        job?.takeIf { !it.ended }?.let { return it }
        val j = Job(pkgs.size)
        job = j
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        fun tell() { main.post { j.watcher?.invoke() } }
        Thread({
            try {
                run(app, pkgs, j, ::tell)
            } catch (e: Exception) {
                // after a stop nothing is wrong, whatever the last request ended with
                if (!j.stop) j.error = e
            }
            j.waiting = 0
            j.ended = true
            tell()
        }, "play-categories").start()
        return j
    }

    private fun run(ctx: Context, pkgs: List<String>, j: Job, tell: () -> Unit) {
        val api = PlayApi(ctx)
        api.stopped = { j.stop }
        api.onWait = { j.waiting = it; tell() }
        api.connect()
        fun log(text: String) { android.util.Log.d("AppShelf", text) }
        log("play: asking about ${pkgs.size} apps as Play Store ${api.client}")
        val unknown = HashSet<String>()
        try {
            PlayRun(
                details = api::details,
                keep = { more ->
                    if (!add(ctx, more)) throw IOException("The answers could not be saved")
                    unknown += more.values.filter { it.isNotEmpty() && PlayCategory.map(it) == null && it !in PlayCategory.NONE }
                    j.found += more.count { it.value.isNotEmpty() }
                    j.done += more.size
                },
                stopped = { j.stop },
                pause = { Thread.sleep(if (api.limited) PAUSE_SLOW else PAUSE) },
                step = { j.asked++; tell() },
                log = ::log,
            ).run(pkgs)
        } finally {
            if (unknown.isNotEmpty()) log("play: categories that are not known here: ${unknown.sorted()}")
        }
    }
}
