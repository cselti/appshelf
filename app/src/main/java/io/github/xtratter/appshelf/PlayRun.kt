package io.github.xtratter.appshelf

import java.io.IOException

/**
 * One run of asking Google Play about apps, one by one: what is stored, what is left for another time and when to give
 * up. [details] asks about one app (null — Play does not have it), [keep] stores answers, [pause] is called between two
 * apps and [step] after each one. No Android dependencies, covered by unit tests.
 *
 * «Nothing» is stored for good, so it must be true. When an app seems to have no category, it may also be that Google has
 * moved it in the reply. Then the run asks once about an app that everybody knows and that has a category ([CHECK]): if
 * that can be read, the answer for the other app is true; if it stands somewhere else, the place is learned from it.
 */
internal class PlayRun(
    private val details: (String) -> ProtoMessage?,
    private val keep: (Map<String, String>) -> Unit,
    private val stopped: () -> Boolean = { false },
    private val pause: () -> Unit = {},
    private val step: () -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    companion object {
        /** Google Maps. Named in the text that the user reads before asking, because it is not one of their apps. */
        const val CHECK = "com.google.android.apps.maps"
        const val CHECK_CATEGORY = "TRAVEL_AND_LOCAL"
        /** Answers received before they are saved. */
        private const val GROUP = 10
        /** So many apps in a row that cannot be asked about: it is not the apps. */
        private const val FAILURES = 3
    }

    /** Has this run seen that it can read categories? */
    private var sure = false
    private var checked = false
    private var place: String? = null

    /** Ask about [pkgs]. Ends with an exception if it cannot go on; what was answered until then is kept in any case. */
    fun run(pkgs: List<String>) {
        val answers = LinkedHashMap<String, String>()
        fun save() { if (answers.isNotEmpty()) { keep(LinkedHashMap(answers)); answers.clear() } }
        var gone = 0; var bare = 0; var unsure = 0; var failed = 0
        var inRow = 0
        var failure: IOException? = null
        try {
            for ((i, pkg) in pkgs.withIndex()) {
                if (i > 0) pause()
                if (stopped()) throw PlayStopped()
                try {
                    val payload = details(pkg)
                    if (payload == null) { answers[pkg] = ""; gone++ } else {
                        val category = read(payload)
                        if (category == null) unsure++ else { answers[pkg] = category; if (category.isEmpty()) bare++ }
                    }
                    inRow = 0
                } catch (e: IOException) {
                    // one app that Play cannot answer about must not keep the others from being asked about
                    if (!onlyThisApp(e)) throw e
                    failed++; failure = e
                    if (++inRow >= FAILURES) throw e
                }
                step()
                if (answers.size >= GROUP) save()
            }
            if (failure != null && failed == pkgs.size) throw failure
        } finally {
            save()
            log("play: of ${pkgs.size}, $gone not on Play, $bare without a category, $unsure not certain, $failed failed")
        }
    }

    /** The category in a reply; empty — it has none; null — it cannot be told whether it has one. */
    private fun read(payload: ProtoMessage): String? {
        val document = PlayCategory.document(payload) ?: throw PlayException("The Play reply has no app", kind = PlayException.Kind.EMPTY)
        var category = PlayCategory.categoryOf(document, place)
        if (!PlayCategory.certain(category) && !sure) {
            check()
            category = PlayCategory.categoryOf(document, place)
        }
        if (PlayCategory.certain(category)) sure = true
        return category.takeIf { sure }
    }

    private fun check() {
        if (checked) return
        checked = true
        val payload = try {
            details(CHECK)
        } catch (e: IOException) {
            if (!onlyThisApp(e)) throw e
            null
        }
        // not to be had in this country, for example: then nothing can be told
        val document = payload?.let { PlayCategory.document(it) } ?: return
        if (!PlayCategory.certain(PlayCategory.categoryOf(document))) {
            log("play: the category is not where it was; " + PlayCategory.shape(payload))
            place = PlayCategory.placeOf(document, CHECK_CATEGORY)
                ?: throw PlayException("The Play reply has no categories", kind = PlayException.Kind.NO_CATEGORIES)
            log("play: found at $place")
        }
        sure = true
    }

    /** Is it only about one app? Not when the account has no access, Play asks to slow down, or there is no connection. */
    private fun onlyThisApp(e: IOException): Boolean = when (e) {
        is ProtoException -> true
        is PlayException -> e.code != 401 && !PlayCategory.limited(e.code) && e.kind != PlayException.Kind.NO_CATEGORIES
        else -> false
    }
}
