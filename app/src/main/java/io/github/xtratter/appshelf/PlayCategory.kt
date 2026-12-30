package io.github.xtratter.appshelf

import org.json.JSONObject
import java.io.IOException

/**
 * Why a request to Google Play failed; [code] is the HTTP status if there was one. The screen has a text for each [kind].
 * [retryAfter] is how many seconds the server asks to wait before the next request; 0 — it did not say.
 */
class PlayException(message: String, val code: Int = 0, val kind: Kind = Kind.SERVER, val retryAfter: Int = 0) : IOException(message) {
    enum class Kind {
        /** The [message] is what the server says itself. */
        SERVER, EMPTY, REFUSED, NOT_REGISTERED, NO_PROFILE,
        /** Apps came back, but none with a category: the reply has changed, so nothing of it is kept. */
        NO_CATEGORIES,
    }
}

/** The user stopped the run while it was waiting for Google Play: not a failure. */
class PlayStopped : IOException("stopped")

/**
 * The categories of Google Play: which of ours each one is, how they are read from a reply and how the answers are kept.
 * No Android dependencies, covered by unit tests.
 */
object PlayCategory {
    private const val FORMAT = "AppShelf-play"

    private val OURS = mapOf(
        "MUSIC_AND_AUDIO" to Category.MUSIC,
        "VIDEO_PLAYERS" to Category.VIDEO, "ENTERTAINMENT" to Category.VIDEO,
        "PHOTOGRAPHY" to Category.PHOTOS,
        "SOCIAL" to Category.SOCIAL, "COMMUNICATION" to Category.SOCIAL, "DATING" to Category.SOCIAL,
        "NEWS_AND_MAGAZINES" to Category.NEWS,
        "MAPS_AND_NAVIGATION" to Category.MAPS,
        "PRODUCTIVITY" to Category.PRODUCTIVITY, "BUSINESS" to Category.PRODUCTIVITY,
        "TOOLS" to Category.TOOLS, "LIBRARIES_AND_DEMO" to Category.TOOLS,
        "FINANCE" to Category.FINANCE,
        "SHOPPING" to Category.SHOPPING,
        "HEALTH_AND_FITNESS" to Category.HEALTH, "MEDICAL" to Category.HEALTH,
        "EDUCATION" to Category.EDUCATION, "PARENTING" to Category.EDUCATION,
        "BOOKS_AND_REFERENCE" to Category.BOOKS, "COMICS" to Category.BOOKS,
        "TRAVEL_AND_LOCAL" to Category.TRAVEL,
        "FOOD_AND_DRINK" to Category.FOOD,
        "WEATHER" to Category.WEATHER,
        "SPORTS" to Category.SPORTS,
        "LIFESTYLE" to Category.LIFESTYLE, "BEAUTY" to Category.LIFESTYLE, "HOUSE_AND_HOME" to Category.LIFESTYLE, "EVENTS" to Category.LIFESTYLE,
        "ART_AND_DESIGN" to Category.DESIGN,
        "AUTO_AND_VEHICLES" to Category.VEHICLES,
        "PERSONALIZATION" to Category.PERSONALIZATION,
    )

    /** Categories of Play that say nothing about what an app is for: no tag is suggested for them. */
    val NONE = setOf("ANDROID_WEAR", "WATCH_FACE", "FAMILY")

    /**
     * The names of Play's categories as its English pages show them, for a reply that has the name and not the id. The
     * requests are made in English for this.
     */
    private val NAMES = mapOf(
        "art & design" to "ART_AND_DESIGN", "auto & vehicles" to "AUTO_AND_VEHICLES", "beauty" to "BEAUTY",
        "books & reference" to "BOOKS_AND_REFERENCE", "business" to "BUSINESS", "comics" to "COMICS", "communication" to "COMMUNICATION",
        "dating" to "DATING", "education" to "EDUCATION", "entertainment" to "ENTERTAINMENT", "events" to "EVENTS", "finance" to "FINANCE",
        "food & drink" to "FOOD_AND_DRINK", "health & fitness" to "HEALTH_AND_FITNESS", "house & home" to "HOUSE_AND_HOME",
        "libraries & demo" to "LIBRARIES_AND_DEMO", "lifestyle" to "LIFESTYLE", "maps & navigation" to "MAPS_AND_NAVIGATION",
        "medical" to "MEDICAL", "music & audio" to "MUSIC_AND_AUDIO", "news & magazines" to "NEWS_AND_MAGAZINES", "parenting" to "PARENTING",
        "personalization" to "PERSONALIZATION", "photography" to "PHOTOGRAPHY", "productivity" to "PRODUCTIVITY", "shopping" to "SHOPPING",
        "social" to "SOCIAL", "sports" to "SPORTS", "tools" to "TOOLS", "travel & local" to "TRAVEL_AND_LOCAL",
        "video players & editors" to "VIDEO_PLAYERS", "weather" to "WEATHER",
        // the kinds of games
        "action" to "GAME_ACTION", "adventure" to "GAME_ADVENTURE", "arcade" to "GAME_ARCADE", "board" to "GAME_BOARD", "card" to "GAME_CARD",
        "casino" to "GAME_CASINO", "casual" to "GAME_CASUAL", "educational" to "GAME_EDUCATIONAL", "music" to "GAME_MUSIC",
        "puzzle" to "GAME_PUZZLE", "racing" to "GAME_RACING", "role playing" to "GAME_ROLE_PLAYING", "simulation" to "GAME_SIMULATION",
        "strategy" to "GAME_STRATEGY", "trivia" to "GAME_TRIVIA", "word" to "GAME_WORD",
    )

    /** An id of a category inside a longer text, for example in an address that ends with it. */
    private val INSIDE by lazy { Regex("(?<![A-Za-z_])(GAME_[A-Z_]+|" + (OURS.keys + NONE).sortedByDescending { it.length }.joinToString("|") + ")(?![A-Za-z_])") }

    /** Texts of a document that say other things than its category: the name of the app, its maker, its description. */
    private val NOT_HERE = setOf("5", "6", "7", "22", "23", "27")

    private const val DEEP = 10
    private const val MANY = 40

    /** The id of a category that a text is, or that is inside it. Null — none. */
    private fun idIn(text: String): String? {
        val t = text.trim()
        if (t.isEmpty() || t.length > 300) return null
        if (ID.matches(t)) return t.takeIf { it in OURS || it in NONE || it == "GAME" || it.startsWith("GAME_") }
        return INSIDE.find(t)?.value
    }

    /** Which category of Play a text names: by its id, by an id inside it, or by its English name. Null — none. */
    internal fun named(text: String): String? = idIn(text) ?: NAMES[text.trim().lowercase()]

    /**
     * Does this answer name a category that is known here? Then the reply was read at the right place. Not a bare
     * «GAME», which comes from the type of an app and is there also when the category is not, and not an unknown name.
     */
    internal fun certain(answer: String): Boolean = answer.isNotEmpty() && answer != "GAME" && (map(answer) != null || answer in NONE)

    /**
     * Every place of a [document] where a text names a category of Play, as the path of field numbers to it and the
     * category. For a reply that has the category somewhere else than [categoryOf] looks.
     */
    internal fun places(document: ProtoMessage): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun walk(m: ProtoMessage, path: String, depth: Int) {
            for ((number, data) in m.parts()) {
                if (out.size >= MANY) return
                val at = if (path.isEmpty()) "$number" else "$path.$number"
                if (at in NOT_HERE) continue
                // a message inside first: its bytes have the texts of its fields in them, and the place must be the field
                val before = out.size
                if (depth < DEEP && data.isNotEmpty()) runCatching { walk(ProtoMessage(data), at, depth + 1) }
                if (out.size == before) named(data.toString(Charsets.UTF_8))?.let { out += at to it }
            }
        }
        walk(document, "", 0)
        return out
    }

    /** Where a [document] names the [category] that it is known to have: the shortest path. Null — nowhere. */
    internal fun placeOf(document: ProtoMessage, category: String): String? =
        places(document).filter { it.second == category }.map { it.first }.minWithOrNull(compareBy({ it.length }, { it }))

    /** A text that may be the name of a category that is not known here yet: short, of words only. */
    private val NAME = Regex("[\\p{L}][\\p{L} &,'-]{1,39}")

    /** The texts that a [document] has at the place [path], a path of field numbers. */
    private fun textsAt(document: ProtoMessage, path: String): List<String> {
        var level = listOf(document)
        val numbers = path.split('.').map { it.toInt() }
        for ((i, number) in numbers.withIndex()) {
            val parts = level.flatMap { m -> m.parts().filter { it.first == number }.map { it.second } }
            if (i == numbers.lastIndex) return parts.map { it.toString(Charsets.UTF_8) }
            level = parts.mapNotNull { runCatching { ProtoMessage(it) }.getOrNull() }
        }
        return emptyList()
    }

    /** The document of a reply about one app; null — the reply has none. */
    internal fun document(payload: ProtoMessage): ProtoMessage? = payload.message(PAYLOAD_DETAILS)?.message(4)

    /** The categories of Play that are known here, without the kinds of games. */
    val KNOWN: Set<String> get() = OURS.keys + NONE

    /**
     * Which of our categories the category [id] of Play is: every kind of game (GAME_PUZZLE, GAME_RACING…) is a game.
     * Null for one that is left out on purpose, and for one that Play has added since.
     */
    fun map(id: String): Category? = when {
        id == "GAME" || id.startsWith("GAME_") -> Category.GAMES
        else -> OURS[id] ?: NAMES[id.lowercase()]?.let { known -> if (known.startsWith("GAME_")) Category.GAMES else OURS[known] }
    }

    // ---------- when Play asks to slow down ----------

    /** Waits before the second, third and fourth try, in seconds. After that the run gives up and keeps what it has. */
    private val WAITS = listOf(5, 15, 45)
    /** Longer than this is not waited for: the user would think that the app hangs. */
    private const val LONGEST = 120

    /** Does this status say «too many requests, come back later»? */
    fun limited(code: Int): Boolean = code == 429 || code == 503

    /**
     * How many seconds to wait before trying again, after the try number [attempt] (0 — the first) was turned away with
     * [limited]; [retryAfter] is what the server asks for, 0 — nothing. Null — give up: it was tried often enough, or the
     * server asks for more patience than is reasonable.
     */
    fun wait(attempt: Int, retryAfter: Int): Int? {
        val own = WAITS.getOrNull(attempt) ?: return null
        return maxOf(own, retryAfter).takeIf { it <= LONGEST }
    }

    /** The value of the header «Retry-After» as seconds; 0 if it is not a number of seconds (it may be a date). */
    fun retryAfter(header: String?): Int = header?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    // ---------- replies ----------

    // field numbers of the reply: ResponseWrapper, then Payload
    private const val PAYLOAD = 1
    private const val COMMANDS = 2
    private const val DISPLAY_ERROR = 2
    private const val PAYLOAD_DETAILS = 2
    // of a document; the category is in its annotations, and in older replies in its details of an app
    private const val DOC_ID = 1
    private const val DOC_DETAILS = 13
    private const val DOC_ANNOTATIONS = 15
    private const val CATEGORY_INFO = 53
    private const val INFO_TYPE = 1
    private const val INFO_CATEGORY = 2
    private const val APP_DETAILS = 1
    private const val APP_CATEGORY = 7
    private const val APP_TYPE = 18
    /** What an id of a category or a type looks like: TOOLS, GAME_PUZZLE, APPLICATION. */
    private val ID = Regex("[A-Z][A-Z0-9_]{2,40}")

    /** Reads a ResponseWrapper and returns its payload. An error message from the server becomes an exception. */
    internal fun payload(reply: ByteArray): ProtoMessage {
        val wrapper = ProtoMessage(reply)
        val error = wrapper.message(COMMANDS)?.text(DISPLAY_ERROR).orEmpty()
        if (error.isNotEmpty()) throw PlayException(error)
        return wrapper.message(PAYLOAD) ?: throw PlayException("The Play reply is empty", kind = PlayException.Kind.EMPTY)
    }

    /** The server's own message from an error reply. Not every error reply has one. */
    internal fun serverMessage(reply: ByteArray): String =
        runCatching { ProtoMessage(reply).message(COMMANDS)?.text(DISPLAY_ERROR) }.getOrNull().orEmpty()

    private fun app(document: ProtoMessage) = document.message(DOC_DETAILS)?.message(APP_DETAILS)

    private fun info(document: ProtoMessage) = document.message(DOC_ANNOTATIONS)?.message(CATEGORY_INFO)

    /**
     * Where the reply about one app has its category for a Play Store of 2026, found on a phone: in the details of the
     * app, first its English name and then its id.
     */
    private val PLACES = listOf("13.1.66.9.1.1", "13.1.66.9.1.3")

    /**
     * The category of a document; empty — it has none. An exact id counts more than a name wherever it stands, because
     * some names are used twice («Sports»). [learned] is one more place to look at. Of an app with only «game or not», a
     * game is still a game. A text at a known place that names no known category is returned as it is, if it looks like
     * a name: it is kept with the answers, so that a later version that knows it needs no new request.
     */
    internal fun categoryOf(document: ProtoMessage, learned: String? = null): String {
        val info = info(document)
        val app = app(document)
        val texts = (listOf(info?.text(INFO_CATEGORY).orEmpty()) + app?.texts(APP_CATEGORY).orEmpty() +
            (PLACES + listOfNotNull(learned)).flatMap { textsAt(document, it) }).map { it.trim() }.filter { it.isNotEmpty() }
        texts.firstNotNullOfOrNull { t -> idIn(t)?.takeIf { it != "GAME" } }?.let { return it }
        val game = info?.text(INFO_TYPE).equals("GAME", ignoreCase = true) || app?.text(APP_TYPE).equals("GAME", ignoreCase = true)
        val name = texts.firstNotNullOfOrNull { NAMES[it.lowercase()] }
        return when {
            game -> name?.takeIf { it.startsWith("GAME_") } ?: if (name == "SPORTS") "GAME_SPORTS" else "GAME"
            name != null -> name
            else -> texts.firstOrNull { ID.matches(it) || NAME.matches(it) }.orEmpty()
        }
    }

    /** The category in a reply to «details» of one app; null — the reply has no app. */
    internal fun single(payload: ProtoMessage): String? = document(payload)?.let { categoryOf(it) }

    /**
     * For the log, when Google has changed the reply about the app of the check ([PlayRun]): which fields it has, as
     * numbers, and where there are texts that look like an id. Only for that app, which is the same for everybody.
     */
    internal fun shape(payload: ProtoMessage): String {
        val document = document(payload)
        val ids = ArrayList<String>()
        ids(payload, "", 0, ids)
        return "payload ${payload.numbers()}, document ${document?.numbers() ?: "none"}, app ${document?.let { app(it) }?.numbers() ?: "none"}, " +
            "annotations ${document?.message(DOC_ANNOTATIONS)?.numbers() ?: "none"}, ids $ids"
    }

    private const val DEPTH = 8
    private const val IDS = 60

    private fun ids(m: ProtoMessage, path: String, depth: Int, out: MutableList<String>) {
        for ((number, data) in m.parts()) {
            if (out.size >= IDS) return
            val at = if (path.isEmpty()) "$number" else "$path.$number"
            val text = data.toString(Charsets.UTF_8)
            if (ID.matches(text)) out += "$at=$text"
            // any bytes may read as a message by chance: that only adds a line to a log
            else if (depth < DEPTH && data.isNotEmpty()) runCatching { ids(ProtoMessage(data), at, depth + 1, out) }
        }
    }

    // ---------- the answers on the phone ----------

    /** What Play said, by package: its own id of the category, so that a better [map] needs no new request; empty — nothing. */
    fun write(answers: Map<String, String>): String {
        val apps = JSONObject()
        for (pkg in answers.keys.sorted()) apps.put(pkg, answers.getValue(pkg))
        return JSONObject().put("format", FORMAT).put("version", VERSION).put("apps", apps).toString(2) + "\n"
    }

    /** 3: «nothing» is stored only after the run has seen that it can read categories ([PlayRun]). */
    private const val VERSION = 3

    fun parse(text: String): Map<String, String> {
        if (text.isBlank()) return emptyMap()
        val o = JSONObject(text)
        require(o.optString("format") == FORMAT) { "not AppShelf Play answers" }
        val apps = o.optJSONObject("apps") ?: return emptyMap()
        val all = apps.keys().asSequence().associateWith { apps.optString(it) }
        // earlier versions also stored «nothing» when they had not found the category: those apps are asked about again
        return if (o.optInt("version") < VERSION) all.filterValues { it.isNotEmpty() } else all
    }

    /**
     * Which of the [apps] to ask Play about: those that came from it, have no tags and no answer yet. Google knows these
     * apps on this phone already; apps from other places are never asked about.
     */
    fun askable(apps: List<AppInfo>, book: TagBook, answers: Map<String, String>): List<AppInfo> =
        apps.filter { it.source == Source.PLAY && it.pkg !in answers && book.of(it.pkg).isEmpty() }

    /**
     * What kind an app is: Play's answer first, it is finer than what Android has. But Play calls both an app about sports
     * and a sports game «Sports»: if Android knows that it is a game, it is one.
     */
    fun kind(answers: Map<String, String>): (AppInfo) -> Category? = { app ->
        val play = answers[app.pkg]?.let { map(it) }
        if (play == null || (play == Category.SPORTS && app.category == Category.GAMES)) app.category else play
    }
}
