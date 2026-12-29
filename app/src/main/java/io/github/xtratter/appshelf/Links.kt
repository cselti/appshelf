package io.github.xtratter.appshelf

import org.json.JSONArray
import org.json.JSONObject

/** Ссылка, откуда можно скачать приложение: GitHub, Telegram, сайт… [label] — подпись (необязательно). */
data class Link(val url: String, val label: String = "")

/** Что за ссылка — по адресу. [obtainium] — Obtainium умеет ставить и обновлять приложения оттуда. */
enum class LinkKind(val title: Int, val obtainium: Boolean = false) {
    GITHUB(R.string.lk_github, true),
    GITLAB(R.string.lk_gitlab, true),
    CODEBERG(R.string.lk_codeberg, true),
    FDROID(R.string.lk_fdroid),
    TELEGRAM(R.string.lk_telegram),
    FOURPDA(R.string.lk_4pda),
    APK(R.string.lk_apk),
    SITE(R.string.lk_site),
}

/** The user's own links of one app; an empty list — removed. */
data class LinkEntry(override val updated: Long, val links: List<Link>) : Entry

/**
 * What opened lists have brought without a date (CSV) and the server does not have yet. In a sync it is newer than what
 * the server has without a date: that is from a list opened earlier, or from another phone.
 */
data class Opened(val links: Map<String, LinkEntry> = emptyMap(), val reviews: ReviewBook = ReviewBook()) {
    /** Also with the list [s], opened now. */
    fun plus(s: Snapshot) = Opened(Entry.merge(links, undated(s.links)), Reviews.merge(reviews, ReviewBook(undated(s.reviews.notes), undated(s.reviews.rates))))

    private fun <E : Entry> undated(m: Map<String, E>) = m.filterValues { it.updated == 0L }
}

/** Ссылки: тип, короткая подпись, слияние, файлы. Без Android-зависимостей — проверяется unit-тестами. */
object Links {
    private const val MINE = "AppShelf-links"
    private const val CATALOG = "AppShelf-sources"

    private fun host(url: String) = Regex("^[a-zA-Z]+://([^/?#:]+)").find(url.trim())?.groupValues?.get(1)?.lowercase()?.removePrefix("www.").orEmpty()

    private fun path(url: String) = url.trim().replace(Regex("^[a-zA-Z]+://[^/?#]+"), "").substringBefore('?').substringBefore('#').trim('/')

    fun kind(url: String): LinkKind {
        val h = host(url)
        return when {
            path(url).endsWith(".apk", true) -> LinkKind.APK
            h == "github.com" -> LinkKind.GITHUB
            h == "gitlab.com" -> LinkKind.GITLAB
            h == "codeberg.org" -> LinkKind.CODEBERG
            h == "f-droid.org" || h == "apt.izzysoft.de" -> LinkKind.FDROID
            h == "t.me" || h == "telegram.me" -> LinkKind.TELEGRAM
            h == "4pda.to" || h == "4pda.ru" -> LinkKind.FOURPDA
            else -> LinkKind.SITE
        }
    }

    /** Коротко, что за ссылка: «Xtratter/droidtop», «@channel», «example.com». */
    fun short(url: String): String {
        val h = host(url)
        val parts = path(url).split('/').filter { it.isNotEmpty() }
        return when (kind(url)) {
            LinkKind.GITHUB, LinkKind.GITLAB, LinkKind.CODEBERG -> parts.take(2).joinToString("/").ifEmpty { h }
            LinkKind.TELEGRAM -> parts.firstOrNull()?.let { if (it == "s" || it == "c") parts.getOrNull(1) else it }?.let { "@$it" } ?: h
            LinkKind.APK -> parts.lastOrNull() ?: h
            else -> h
        }
    }

    /**
     * Куда вести, чтобы установить: для корня репозитория GitHub / Codeberg — сразу последний релиз,
     * для GitLab — список релизов; остальные ссылки — как есть.
     */
    fun installUrl(url: String): String {
        val parts = path(url).split('/').filter { it.isNotEmpty() }
        if (parts.size != 2) return url.trim()
        val base = url.trim().substringBefore('?').substringBefore('#').trimEnd('/')
        return when (kind(url)) {
            LinkKind.GITHUB -> "$base/releases/latest"
            LinkKind.CODEBERG, LinkKind.GITLAB -> "$base/releases"
            else -> url.trim()
        }
    }

    /** Похожа ли строка на ссылку, которую можно сохранить. */
    fun valid(url: String) = Regex("^https?://[^\\s/?#]+\\.[^\\s/?#]+.*", RegexOption.IGNORE_CASE).matches(url.trim())

    /** Для сравнения: одна и та же ссылка без «www», «/» в конце и регистра адреса. */
    fun same(a: String, b: String) = key(a) == key(b)

    private fun key(url: String) = url.trim().lowercase().replace(Regex("^https?://(www\\.)?"), "").trimEnd('/')

    /** Что показать для приложения: сначала свои ссылки, затем из каталога (без повторов); true — из каталога. */
    fun combined(mine: List<Link>?, catalog: List<Link>?): List<Pair<Link, Boolean>> {
        val out = ArrayList<Pair<Link, Boolean>>()
        mine?.forEach { l -> if (out.none { same(it.first.url, l.url) }) out += l to false }
        catalog?.forEach { l -> if (out.none { same(it.first.url, l.url) }) out += l to true }
        return out
    }

    // ---------- файлы ----------

    fun linksJson(list: List<Link>) = JSONArray().apply {
        for (l in list) put(JSONObject().apply { put("url", l.url); if (l.label.isNotBlank()) put("label", l.label) })
    }

    fun parseLinks(arr: JSONArray?): List<Link> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i)
            val url = o?.optString("url") ?: arr.optString(i)
            if (url.isNullOrBlank()) null else Link(url.trim(), o?.optString("label").orEmpty().trim())
        }
    }

    /**
     * links.json: the user's own links with their dates and, on the WebDAV server, also the notes and ratings ([reviews]).
     * Versions before reviews.json keep the note there too, with one date for it and the links: for them «updated» is the
     * newest of both. «linksUpdated» and «noteUpdated» are always written, even 0: an entry without them is from such a version.
     */
    fun writeMine(m: Map<String, LinkEntry>, reviews: ReviewBook = ReviewBook()): String {
        val apps = JSONObject()
        for (pkg in (m.keys + reviews.notes.keys + reviews.rates.keys).sorted()) {
            val linked = m[pkg]?.updated ?: 0
            val noted = reviews.notes[pkg]?.updated ?: 0
            apps.put(pkg, JSONObject().apply {
                put("updated", maxOf(linked, noted))
                put("links", linksJson(m[pkg]?.links.orEmpty())); put("linksUpdated", linked)
                put("noteUpdated", noted)
                Reviews.put(this, reviews, pkg)
            })
        }
        return JSONObject().apply { put("format", MINE); put("version", 1); put("apps", apps) }.toString(2) + "\n"
    }

    /** The objects of the apps in links.json. */
    private fun apps(text: String): Map<String, JSONObject> {
        if (text.isBlank()) return emptyMap()
        val o = JSONObject(text)
        require(o.optString("format") == MINE) { "not AppShelf links" }
        val apps = o.optJSONObject("apps") ?: return emptyMap()
        return apps.keys().asSequence().associateWith { apps.getJSONObject(it) }
    }

    /** The links in links.json; see [writeMine] for the dates. */
    fun parseMine(text: String): Map<String, LinkEntry> = apps(text).mapValues { (_, e) ->
        LinkEntry(if (e.has("linksUpdated")) e.optLong("linksUpdated") else e.optLong("updated"), parseLinks(e.optJSONArray("links")))
    }.filterValues { it.updated > 0 || it.links.isNotEmpty() }   // otherwise the app has only a note or a rating

    /** The notes and ratings in links.json: on the server, or on the phone if an older version wrote it. */
    fun parseReviews(text: String): ReviewBook = Reviews.read(apps(text)) { it.optLong("updated") }

    /** Каталог (sources.json): только ссылки, без дат и удалённых. */
    fun writeCatalog(m: Map<String, List<Link>>): String {
        val apps = JSONObject()
        for (pkg in m.keys.sorted()) if (m.getValue(pkg).isNotEmpty()) apps.put(pkg, linksJson(m.getValue(pkg)))
        return JSONObject().apply { put("format", CATALOG); put("version", 1); put("apps", apps) }.toString(2) + "\n"
    }

    /** Каталог: у приложения — массив ссылок (или объект с полем «links», как в личном файле). */
    fun parseCatalog(text: String): Map<String, List<Link>> {
        val o = JSONObject(text)
        require(o.optString("format") == CATALOG || o.optString("format") == MINE) { "not an AppShelf catalog" }
        val apps = o.optJSONObject("apps") ?: return emptyMap()
        return apps.keys().asSequence().associateWith { pkg ->
            apps.optJSONArray(pkg)?.let { parseLinks(it) } ?: parseLinks(apps.optJSONObject(pkg)?.optJSONArray("links"))
        }.filterValues { it.isNotEmpty() }
    }
}
