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
    /** Apps in one request. */
    private const val CHUNK = 50
    /** With fewer apps than this in a reply, «none has a category» may be true. */
    private const val ENOUGH = 3
    /** Between requests for single apps, milliseconds. */
    private const val PAUSE = 150L
    /** The same after Play has asked to slow down once in the run. */
    private const val PAUSE_SLOW = 1_000L
    /** Apps asked about one by one before their answers are saved and the progress is shown. */
    private const val GROUP = 10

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

    /** The apps to ask about now ([PlayCategory.askable]): of this phone, so none while a saved list is open. */
    fun askable(a: MainActivity): List<AppInfo> {
        val apps = a.installed?.takeIf { a.restore == null } ?: return emptyList()
        return PlayCategory.askable(a.visible(apps), TagStore.book(a), answers(a))
    }

    /** One run of asking. The numbers change on the worker thread; [watcher] is called on the main thread after a change. */
    class Job(val total: Int) {
        /** Apps asked about so far, and those of them that Play has a category for. */
        @Volatile var done = 0
        @Volatile var found = 0
        /** Set by the user: stop before the next request. What was answered so far is kept. */
        @Volatile var stop = false
        @Volatile var ended = false
        @Volatile var error: Exception? = null
        /** Seconds left of a wait that Play asked for; 0 — not waiting. */
        @Volatile var waiting = 0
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
            } catch (e: PlayStopped) {
                // the user stopped it during a wait: what was answered so far is kept, as with any stop
            } catch (e: Exception) {
                j.error = e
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
        val unknown = HashSet<String>()
        fun keep(answers: Map<String, String>) {
            if (!add(ctx, answers)) throw IOException("The answers could not be saved")
            unknown += answers.values.filter { it.isNotEmpty() && PlayCategory.map(it) == null && it !in PlayCategory.NONE }
            j.found += answers.count { it.value.isNotEmpty() }
            j.done += answers.size
            tell()
        }

        // The reply about several apps at once: enough if it has categories, and it shows which apps Play has at all.
        val first = pkgs.take(CHUNK)
        val payload = api.bulk(first)
        val got = PlayCategory.bulk(payload)
        val bulk = got.size < ENOUGH || got.values.any { it.isNotEmpty() }
        // what a first reply looks like, without anything about the apps: to see it if Google changes the reply
        android.util.Log.d("AppShelf", "play: as Play Store ${api.client}; ${first.size} asked, ${got.size} came, ${got.count { it.value.isNotEmpty() }} with a category; " +
            PlayCategory.shape(payload))
        if (bulk) {
            // an app that did not come back is not on Play: remembered too, so that it is not asked about again
            keep(first.associateWith { got[it].orEmpty() })
            for (chunk in pkgs.drop(CHUNK).chunked(CHUNK)) {
                if (j.stop) return
                val more = PlayCategory.bulk(api.bulk(chunk))
                keep(chunk.associateWith { more[it].orEmpty() })
            }
        } else {
            // It has none: each app is asked about on its own. Where that reply has the category is learned from the
            // first of them, because Google moves it; nothing is kept if it cannot be found.
            val probe = got.keys.take(ENOUGH).mapNotNull { api.details(it)?.let { p -> PlayCategory.document(p) } }
            val known = probe.count { PlayCategory.categoryOf(it).isNotEmpty() }
            val place = if (known > 0) null else PlayCategory.learn(probe)
            android.util.Log.d("AppShelf", "play: ${probe.size} asked one by one, $known with a category where it used to be, " +
                "learned place ${place ?: "none"}, places ${probe.map { d -> PlayCategory.places(d).map { it.first } }}")
            if (known == 0 && place == null) throw PlayException("The Play reply has no categories", kind = PlayException.Kind.NO_CATEGORIES)
            var gone = 0
            var bare = 0
            for (group in pkgs.chunked(GROUP)) {
                val answers = LinkedHashMap<String, String>()
                for (pkg in group) {
                    if (j.stop) return
                    val document = api.details(pkg)?.let { PlayCategory.document(it) }
                    val category = if (document == null) "" else PlayCategory.categoryOf(document).ifEmpty { place?.let { PlayCategory.categoryAt(document, it) }.orEmpty() }
                    if (document == null) gone++ else if (category.isEmpty()) bare++
                    answers[pkg] = category
                    Thread.sleep(if (api.limited) PAUSE_SLOW else PAUSE)
                }
                keep(answers)
            }
            android.util.Log.d("AppShelf", "play: ${j.done} asked one by one, ${j.found} with a category, $gone not on Play, $bare on Play without a category" +
                if (api.limited) ", slowed down by Play" else "")
        }
        if (unknown.isNotEmpty()) android.util.Log.d("AppShelf", "play: categories that are not known here: ${unknown.sorted()}")
    }
}
