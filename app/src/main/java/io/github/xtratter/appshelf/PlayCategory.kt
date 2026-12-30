package io.github.xtratter.appshelf

import org.json.JSONObject
import java.io.IOException

/** Why a request to Google Play failed; [code] is the HTTP status if there was one. The screen has a text for each [kind]. */
class PlayException(message: String, val code: Int = 0, val kind: Kind = Kind.SERVER) : IOException(message) {
    enum class Kind {
        /** The [message] is what the server says itself. */
        SERVER, EMPTY, REFUSED, NOT_REGISTERED, NO_PROFILE,
        /** Apps came back, but none with a category: the reply has changed, so nothing of it is kept. */
        NO_CATEGORIES,
    }
}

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

    /** The categories of Play that are known here, without the kinds of games. */
    val KNOWN: Set<String> get() = OURS.keys + NONE

    /**
     * Which of our categories the category [id] of Play is: every kind of game (GAME_PUZZLE, GAME_RACING…) is a game.
     * Null for one that is left out on purpose, and for one that Play has added since.
     */
    fun map(id: String): Category? = when {
        id == "GAME" || id.startsWith("GAME_") -> Category.GAMES
        else -> OURS[id]
    }

    // ---------- replies ----------

    // field numbers of the reply: ResponseWrapper, then Payload
    private const val PAYLOAD = 1
    private const val COMMANDS = 2
    private const val DISPLAY_ERROR = 2
    private const val PAYLOAD_DETAILS = 2
    private const val PAYLOAD_BULK_DETAILS = 19
    // of a document, and of its details of an app
    private const val DOC_ID = 1
    private const val DOC_DETAILS = 13
    private const val APP_DETAILS = 1
    private const val APP_CATEGORY = 7
    private const val APP_TYPE = 18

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

    /** The category of a document; empty — it has none. Of an app with only «game or not», a game is still a game. */
    internal fun categoryOf(document: ProtoMessage): String {
        val app = app(document) ?: return ""
        return app.texts(APP_CATEGORY).firstOrNull { it.isNotBlank() }?.trim()
            ?: if (app.text(APP_TYPE).equals("GAME", ignoreCase = true)) "GAME" else ""
    }

    /** The apps of a reply to «bulkDetails» with their categories. An app that Play does not have is not in it. */
    internal fun bulk(payload: ProtoMessage): Map<String, String> {
        val found = LinkedHashMap<String, String>()
        for (entry in payload.message(PAYLOAD_BULK_DETAILS)?.messages(1).orEmpty()) {
            val document = entry.message(1) ?: continue
            val id = document.text(DOC_ID)
            if (id.isNotEmpty()) found[id] = categoryOf(document)
        }
        return found
    }

    /** The category in a reply to «details» of one app; null — the reply has no app. */
    internal fun single(payload: ProtoMessage): String? = payload.message(PAYLOAD_DETAILS)?.message(4)?.let { categoryOf(it) }

    /** For the log: which fields the details of the first app have. Numbers only, nothing of their content. */
    internal fun shape(payload: ProtoMessage): String {
        val document = payload.message(PAYLOAD_BULK_DETAILS)?.messages(1)?.firstNotNullOfOrNull { it.message(1) }
            ?: payload.message(PAYLOAD_DETAILS)?.message(4) ?: return "no document"
        return "document ${document.numbers()}, app ${app(document)?.numbers() ?: "none"}"
    }

    // ---------- the answers on the phone ----------

    /** What Play said, by package: its own id of the category, so that a better [map] needs no new request; empty — nothing. */
    fun write(answers: Map<String, String>): String {
        val apps = JSONObject()
        for (pkg in answers.keys.sorted()) apps.put(pkg, answers.getValue(pkg))
        return JSONObject().put("format", FORMAT).put("version", 1).put("apps", apps).toString(2) + "\n"
    }

    fun parse(text: String): Map<String, String> {
        if (text.isBlank()) return emptyMap()
        val o = JSONObject(text)
        require(o.optString("format") == FORMAT) { "not AppShelf Play answers" }
        val apps = o.optJSONObject("apps") ?: return emptyMap()
        return apps.keys().asSequence().associateWith { apps.optString(it) }
    }

    /**
     * Which of the [apps] to ask Play about: those that came from it, have no tags and no answer yet. Google knows these
     * apps on this phone already; apps from other places are never asked about.
     */
    fun askable(apps: List<AppInfo>, book: TagBook, answers: Map<String, String>): List<AppInfo> =
        apps.filter { it.source == Source.PLAY && it.pkg !in answers && book.of(it.pkg).isEmpty() }

    /** What kind an app is, from every source: Play's answer first, it is finer than what Android has. */
    fun kind(answers: Map<String, String>): (AppInfo) -> Category? = { app -> answers[app.pkg]?.let { map(it) } ?: app.category }
}
