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

    /** What kind an app is, with all that is known on this phone. */
    fun kind(ctx: Context): (AppInfo) -> Category? = PlayCategory.kind(answers(ctx))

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
                j.error = e
            }
            j.ended = true
            tell()
        }, "play-categories").start()
        return j
    }

    private fun run(ctx: Context, pkgs: List<String>, j: Job, tell: () -> Unit) {
        val api = PlayApi(ctx)
        api.connect()
        // null — not known yet: does the reply for several apps have categories, or must each app be asked about?
        var single: Boolean? = null
        val unknown = HashSet<String>()
        for (chunk in pkgs.chunked(CHUNK)) {
            if (j.stop) return
            val payload = api.bulk(chunk)
            var got = PlayCategory.bulk(payload)
            if (single == null && got.size >= ENOUGH) {
                single = got.values.all { it.isEmpty() }
                // what a first reply looks like, without anything about the apps: to see it if Google changes the reply
                android.util.Log.d("AppShelf", "play: ${chunk.size} asked, ${got.size} came, ${got.count { it.value.isNotEmpty() }} with a category; " +
                    PlayCategory.shape(payload))
                if (single) {
                    val probe = got.keys.take(ENOUGH).map { api.details(it) }
                    val named = probe.count { p -> p != null && !PlayCategory.single(p).isNullOrEmpty() }
                    android.util.Log.d("AppShelf", "play: $ENOUGH asked one by one, $named with a category; " +
                        (probe.firstNotNullOfOrNull { it }?.let { PlayCategory.shape(it) } ?: "no reply"))
                    if (named == 0) throw PlayException("The Play reply has no categories", kind = PlayException.Kind.NO_CATEGORIES)
                }
            }
            if (single == true) {
                val one = LinkedHashMap<String, String>()
                for (pkg in got.keys) {
                    if (j.stop) return
                    one[pkg] = api.category(pkg).orEmpty()
                    Thread.sleep(PAUSE)
                }
                got = one
            }
            // an app that did not come back is not on Play: remembered too, so that it is not asked about again
            if (!add(ctx, chunk.associateWith { got[it].orEmpty() })) throw IOException("The answers could not be saved")
            unknown += got.values.filter { it.isNotEmpty() && PlayCategory.map(it) == null && it !in PlayCategory.NONE }
            j.found += got.count { it.value.isNotEmpty() }
            j.done += chunk.size
            tell()
        }
        if (unknown.isNotEmpty()) android.util.Log.d("AppShelf", "play: categories that are not known here: ${unknown.sorted()}")
    }
}
