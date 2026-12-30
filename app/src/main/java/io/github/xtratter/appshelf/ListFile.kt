package io.github.xtratter.appshelf

import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A saved list: when and on which device it was made, the apps, the user's own links to their sources, their tags, and
 * the notes, ratings and favourites ([reviews]).
 * [limited] — the tags it was limited to: other apps were on the phone too, so it must not be taken for the whole list.
 */
data class Snapshot(val created: Long, val device: String, val apps: List<AppInfo>, val links: Map<String, LinkEntry> = emptyMap(),
                    val tags: Map<String, TagEntry> = emptyMap(), val limited: List<String> = emptyList(), val reviews: ReviewBook = ReviewBook())

/** Форматы файла со списком. JSON и CSV можно открыть обратно для восстановления. */
enum class Format(val ext: String, val mime: String) {
    JSON("json", "application/json"),
    MARKDOWN("md", "text/markdown"),
    CSV("csv", "text/csv"),
}

/** Запись и чтение списка приложений. Без Android-зависимостей — проверяется unit-тестами. */
object ListFile {
    private const val MAGIC = "AppShelf"

    /** Сортировка по названию «как в словаре»: без учёта регистра, Ё рядом с Е, латиница и кириллица по алфавиту. */
    fun sorted(apps: List<AppInfo>, locale: Locale = Locale.getDefault()): List<AppInfo> {
        val c = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        return apps.sortedWith { a, b -> c.compare(a.label, b.label).takeIf { it != 0 } ?: a.pkg.compareTo(b.pkg) }
    }

    /** The first character of [label] that can be seen, in upper case: a name may start with spaces or invisible marks of the text direction. */
    fun initial(label: String): String =
        label.dropWhile { it.isWhitespace() || it.isISOControl() || it.category == CharCategory.FORMAT }.take(1).uppercase()

    /** The letter of the section in the list: the first one of the name; for digits and everything else «#». */
    fun section(label: String): String = initial(label).let { if (it.firstOrNull()?.isLetter() == true) it.replace("Ё", "Е") else "#" }

    /**
     * Apps that go into a saved list: without system apps if they are hidden and without the [excluded] ones, which the user
     * has marked as left out. Of the others, those of the packages [tagged] (apps with the chosen tags) or, if it is null,
     * all but the [skipped] ones.
     * A selection ([only]) is an explicit choice: exactly these apps, whatever is hidden or left out.
     */
    fun chosen(all: List<AppInfo>, showSystem: Boolean, excluded: Set<String>, only: Set<String>? = null,
               tagged: Set<String>? = null, skipped: Set<String> = emptySet()): List<AppInfo> =
        if (only != null) all.filter { it.pkg in only }
        else all.filter { (showSystem || !it.system) && it.pkg !in excluded && (if (tagged != null) it.pkg in tagged else it.pkg !in skipped) }

    /** What «All» marks among the [shown] rows: not the apps left out of the list, unless nothing else is shown. */
    fun markAll(shown: List<AppInfo>, excluded: Set<String>): List<String> =
        shown.map { it.pkg }.let { all -> all.filter { it !in excluded }.ifEmpty { all } }

    private const val SELECTED = "AppShelf-selected-"

    /**
     * Suggested name for a new file: «AppShelf-2026-12-28.json», for a [selection] «AppShelf-selected-2026-12-28.json»,
     * for the apps of a [tag] «AppShelf-selected-Games-2026-12-28.json». [tag] may also be several names in one line.
     */
    fun fileName(ms: Long, f: Format, selection: Boolean = false, tag: String? = null): String {
        val part = tag?.let { cut(safeName(it), 60).trim() }.orEmpty()
        return (if (selection || part.isNotEmpty()) SELECTED else "AppShelf-") + (if (part.isEmpty()) "" else "$part-") + date(ms) + "." + f.ext
    }

    /** [s] as a part of a file name: without characters that file systems do not like. */
    fun safeName(s: String): String = s.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim()

    /** The first [max] chars of [s], but not half of a character that takes two. */
    fun cut(s: String, max: Int): String = s.take(max).dropLastWhile { it.isHighSurrogate() }

    /** Is it a saved selection, judging by the [name]? Such a file must not be taken for the whole list of a phone. */
    fun isSelection(name: String): Boolean = name.startsWith(SELECTED)

    fun date(ms: Long): String = if (ms <= 0) "" else day().format(Date(ms))

    private fun day() = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
    private fun iso() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT)

    fun write(s: Snapshot, f: Format, sourceName: (Source) -> String = { it.name }): String = when (f) {
        Format.JSON -> json(s)
        Format.CSV -> csv(s, sourceName)
        Format.MARKDOWN -> markdown(s, sourceName)
    }

    // ---------- JSON ----------

    private fun json(s: Snapshot): String {
        val arr = JSONArray()
        for (a in s.apps) arr.put(JSONObject().apply {
            put("label", a.label)
            put("package", a.pkg)
            put("version", a.versionName)
            put("versionCode", a.versionCode)
            put("source", a.source.name)
            put("installer", a.installer)
            put("initiator", a.initiator)
            put("installed", date(a.firstInstall))
            put("installedMs", a.firstInstall)
            put("updatedMs", a.lastUpdate)
            put("system", a.system)
            s.links[a.pkg]?.takeIf { it.links.isNotEmpty() }?.let { e ->
                put("links", Links.linksJson(e.links))
                put("linksUpdated", e.updated)
            }
            Reviews.put(this, s.reviews, a.pkg)
            s.tags[a.pkg]?.let { e ->   // also without tags: with its date it tells another phone that they were removed
                put("tags", JSONArray(e.tags))
                put("tagsUpdated", e.updated)
            }
        })
        return JSONObject().apply {
            put("format", MAGIC)
            put("formatVersion", 1)
            put("created", iso().format(Date(s.created)))
            put("createdMs", s.created)
            put("device", s.device)
            put("count", s.apps.size)
            if (s.limited.isNotEmpty()) put("limitedToTags", JSONArray(s.limited))
            put("apps", arr)
        }.toString(2) + "\n"
    }

    private fun parseJson(text: String): Snapshot {
        val o = JSONObject(text)
        require(o.optString("format") == MAGIC) { "not an AppShelf list" }
        val arr = o.getJSONArray("apps")
        val links = HashMap<String, LinkEntry>()
        val tags = HashMap<String, TagEntry>()
        val objects = HashMap<String, JSONObject>()
        val apps = (0 until arr.length()).map { i ->
            val a = arr.getJSONObject(i)
            objects[a.getString("package")] = a
            Links.parseLinks(a.optJSONArray("links")).let { if (it.isNotEmpty()) links[a.getString("package")] = LinkEntry(a.optLong("linksUpdated"), it) }
            Tags.names(a.optJSONArray("tags")).let { if (it.isNotEmpty() || a.has("tagsUpdated")) tags[a.getString("package")] = TagEntry(a.optLong("tagsUpdated"), it) }
            AppInfo(
                label = a.optString("label"),
                pkg = a.getString("package"),
                versionName = a.optString("version"),
                versionCode = a.optLong("versionCode"),
                installer = a.optString("installer"),
                initiator = a.optString("initiator"),
                firstInstall = a.optLong("installedMs"),
                lastUpdate = a.optLong("updatedMs"),
                system = a.optBoolean("system"),
            )
        }
        // lists of older versions have one date for links and note; without a note they say nothing about it
        val reviews = Reviews.read(objects) { if (it.has("note")) it.optLong("linksUpdated") else 0 }
        return Snapshot(o.optLong("createdMs"), o.optString("device"), apps, links, tags, Tags.names(o.optJSONArray("limitedToTags")), reviews)
    }

    // ---------- CSV ----------

    private val CSV_HEAD = listOf("label", "package", "version", "source", "installer", "initiator", "installed", "system", "links", "note", "tags", "rate", "favorite")

    private fun csv(s: Snapshot, sourceName: (Source) -> String): String = buildString {
        // without tags, ratings or favourites the file is the same as from versions that do not know them, so that they can still edit it in place
        val withTags = s.tags.values.any { it.tags.isNotEmpty() }
        val withRates = s.reviews.rates.values.any { it.rate > 0 }
        val withFavorites = s.reviews.favorites.values.any { it.favorite }
        append(CSV_HEAD.filter { (withTags || it != "tags") && (withRates || it != "rate") && (withFavorites || it != "favorite") }.joinToString(",")).append("\r\n")
        for (a in s.apps) {
            append(listOfNotNull(a.label, a.pkg, a.versionName, sourceName(a.source), a.installer, a.initiator,
                date(a.firstInstall), a.system.toString(), s.links[a.pkg]?.links.orEmpty().joinToString(" ") { it.url }, s.reviews.note(a.pkg),
                if (withTags) Tags.cell(s.tags[a.pkg]?.tags.orEmpty()) else null,
                if (withRates) s.reviews.rate(a.pkg).let { if (it > 0) it.toString() else "" } else null,
                if (withFavorites) (if (s.reviews.favorite(a.pkg)) "true" else "") else null)
                .joinToString(",") { cell(it) }).append("\r\n")
        }
    }

    private fun cell(v: String) =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    /** Разбор CSV по RFC 4180: кавычки, удвоенные кавычки и переводы строк внутри ячеек. */
    fun csvRows(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && text.getOrNull(i + 1) == '"' -> { sb.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == ',' -> { row += sb.toString(); sb.clear() }
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && text.getOrNull(i + 1) == '\n') i++
                    row += sb.toString(); sb.clear()
                    if (row.any { it.isNotEmpty() }) rows += row
                    row = ArrayList()
                }
                else -> sb.append(ch)
            }
            i++
        }
        if (sb.isNotEmpty() || row.isNotEmpty()) { row += sb.toString(); if (row.any { it.isNotEmpty() }) rows += row }
        return rows
    }

    private fun parseCsv(text: String): Snapshot {
        val rows = csvRows(text.removePrefix("\uFEFF"))
        require(rows.isNotEmpty()) { "empty file" }
        val head = rows[0].map { it.trim().lowercase() }
        val iPkg = head.indexOf("package")
        require(iPkg >= 0) { "no package column" }
        fun col(r: List<String>, name: String) = head.indexOf(name).let { if (it >= 0) r.getOrElse(it) { "" } else "" }
        val links = HashMap<String, LinkEntry>()
        val tags = HashMap<String, TagEntry>()
        val notes = HashMap<String, NoteEntry>()
        val rates = HashMap<String, RateEntry>()
        val favorites = HashMap<String, FavoriteEntry>()
        val apps = rows.drop(1).filter { it.getOrElse(iPkg) { "" }.isNotBlank() }.map { r ->
            // a CSV has no dates of changes: with 0 it does not replace what was set on the phone
            val pkg = r[iPkg].trim()
            col(r, "links").split(' ').filter { Links.valid(it) }.let { urls -> if (urls.isNotEmpty()) links[pkg] = LinkEntry(0, urls.map { Link(it) }) }
            Tags.parseCell(col(r, "tags")).let { if (it.isNotEmpty()) tags[pkg] = TagEntry(0, it) }
            col(r, "note").trim().let { if (it.isNotEmpty()) notes[pkg] = NoteEntry(0, it) }
            Reviews.parseRate(col(r, "rate")).let { if (it > 0) rates[pkg] = RateEntry(0, it) }
            if (Reviews.parseFavorite(col(r, "favorite"))) favorites[pkg] = FavoriteEntry(0, true)
            AppInfo(
                label = col(r, "label").ifBlank { r[iPkg] },
                pkg = pkg,
                versionName = col(r, "version"),
                installer = col(r, "installer"),
                initiator = col(r, "initiator"),
                firstInstall = parseDay(col(r, "installed")),
                system = col(r, "system").equals("true", ignoreCase = true),
            )
        }
        return Snapshot(0, "", apps, links, tags, reviews = ReviewBook(notes, rates, favorites))
    }

    private fun parseDay(s: String): Long = try {
        if (s.isBlank()) 0 else day().apply { timeZone = TimeZone.getDefault() }.parse(s.trim())?.time ?: 0
    } catch (e: Exception) { 0 }

    // ---------- Markdown ----------

    private fun markdown(s: Snapshot, sourceName: (Source) -> String): String = buildString {
        append("# AppShelf — ").append(s.apps.size).append(" apps\n\n")
        if (s.device.isNotEmpty()) append(s.device).append(" · ")
        append(iso().format(Date(s.created))).append("\n\n")
        val withRates = s.reviews.rates.values.any { it.rate > 0 }
        val withTags = s.tags.values.any { it.tags.isNotEmpty() }
        val withLinks = s.links.values.any { it.links.isNotEmpty() }
        val withNotes = s.reviews.notes.values.any { it.note.isNotEmpty() }
        val columns = listOfNotNull("App", "Package", "Source", "Installed", if (withRates) "Rate" else null, if (withTags) "Tags" else null,
            if (withLinks) "Links" else null, if (withNotes) "Note" else null)
        append(columns.joinToString(" | ", "| ", " |\n")).append("|").append("---|".repeat(columns.size)).append("\n")
        for (a in s.apps) {
            append("| ").append(if (s.reviews.favorite(a.pkg)) Reviews.HEART else "").append(md(a.label)).append(" | `").append(a.pkg).append("` | ")
                .append(md(sourceName(a.source))).append(" | ").append(date(a.firstInstall)).append(" |")
            if (withRates) append(" ").append(s.reviews.rate(a.pkg).let { if (it > 0) Reviews.text(it) else "" }).append(" |")
            if (withTags) append(" ").append(md(s.tags[a.pkg]?.tags.orEmpty().joinToString(", "))).append(" |")
            if (withLinks) append(" ").append(s.links[a.pkg]?.links.orEmpty().joinToString(" ") { l ->
                "[" + md(l.label.ifBlank { Links.short(l.url) }).replace("]", "\\]") + "](" + l.url.replace(")", "%29") + ")"
            }).append(" |")
            if (withNotes) append(" ").append(md(s.reviews.note(a.pkg))).append(" |")
            append("\n")
        }
    }

    private fun md(v: String) = v.replace("|", "\\|").replace("\n", " ")

    // ---------- версии на сервере ----------

    /** «AppShelf-POCO F3.json» → «AppShelf-POCO F3_2026-09-30_135307.json»: имя версии с датой и временем. */
    fun versionName(base: String, ms: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.ROOT).apply { timeZone = tz }.format(Date(ms))
        val dot = base.lastIndexOf('.')
        return if (dot > 0) base.substring(0, dot) + "_" + stamp + base.substring(dot) else base + "_" + stamp
    }

    /** Is [name] a dated version of the file [base], as made by [versionName]? */
    fun isVersionOf(name: String, base: String): Boolean {
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        val ext = if (dot > 0) base.substring(dot) else ""
        return Regex(Regex.escape(stem) + "_\\d{4}-\\d{2}-\\d{2}_\\d{6}" + Regex.escape(ext)).matches(name)
    }

    /** Версии этого файла среди [names], которые не входят в [keep] самых новых, — их можно удалить. */
    fun oldVersions(names: List<String>, base: String, keep: Int): List<String> =
        // дата в имени идёт от старших разрядов к младшим — по алфавиту это и есть по времени
        names.filter { isVersionOf(it, base) }.sortedDescending().drop(keep.coerceAtLeast(1))

    private fun trimStart(text: String) = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')

    /**
     * Format in which a readable list [text] can be rewritten in place without losing anything;
     * null for a CSV with columns that AppShelf does not know, or with a «tags», «rate» or «favorite» column of another
     * program that would be changed: names that are too long or repeated, ratings other than 1 to 5, marks other than true and false.
     */
    fun ownFormat(text: String): Format? {
        val t = trimStart(text)
        if (t.startsWith("{")) return Format.JSON
        val rows = csvRows(t)
        val head = rows.firstOrNull().orEmpty().map { it.trim().lowercase() }
        fun all(column: String, keeps: (String) -> Boolean) = head.indexOf(column).let { i -> i < 0 || rows.drop(1).all { keeps(it.getOrElse(i) { "" }) } }
        return Format.CSV.takeIf { head.isNotEmpty() && head.all { it in CSV_HEAD } && all("tags", Tags::keeps) && all("rate", Reviews::keeps) &&
            all("favorite", Reviews::keepsFavorite) }
    }

    /** Прочитать сохранённый список (JSON или CSV — определяется по содержимому). */
    fun read(text: String): Snapshot {
        val t = trimStart(text)
        return if (t.startsWith("{")) parseJson(t) else parseCsv(t)
    }
}
