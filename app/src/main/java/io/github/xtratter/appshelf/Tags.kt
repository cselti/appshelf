package io.github.xtratter.appshelf

import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import kotlin.random.Random

/**
 * The user's own label for apps. The [name] identifies it (ignoring case). The [color] and the [category] go only into
 * tags.json and the app settings file, saved lists have only names; the user's links exported for the catalog have the
 * [category] too ([LinkStore.catalogExport]). The [category] says that apps of this kind are
 * suggested for the tag: it stays when the tag gets another name, and at most one tag has it.
 */
data class Tag(val name: String, val color: Int, val category: Category? = null)

/**
 * Tags of one app and when they were changed. When merging, the newer entry wins; an empty list means that the tags were
 * removed, so an older saved list does not bring them back.
 */
data class TagEntry(override val updated: Long, val tags: List<String>) : Entry

/** All tags of this phone, also those without apps, and the tags of each app by package. */
data class TagBook(val tags: List<Tag> = emptyList(), val apps: Map<String, TagEntry> = emptyMap()) {
    private val byName = tags.associateBy { Tags.key(it.name) }

    fun find(name: String): Tag? = byName[Tags.key(name)]

    /** What kind the app [pkg] is according to its tags: the category of the first of them that has one. */
    fun category(pkg: String): Category? = of(pkg).firstNotNullOfOrNull { it.category }

    /** The tag that apps of the [category] are suggested for, whatever its name is now. */
    fun forCategory(category: Category): Tag? = tags.firstOrNull { it.category == category }

    /** Tags of the app [pkg] in the order of [tags], like in the filter row. */
    fun of(pkg: String): List<Tag> = known(apps[pkg]?.tags.orEmpty())

    fun has(pkg: String, name: String): Boolean = apps[pkg]?.tags.orEmpty().any { Tags.same(it, name) }

    /** For the filters: has the app [pkg] one of the tags [names] or, if [untagged], no tags? They add up; with neither, any app matches. */
    fun matches(pkg: String, names: Set<String>, untagged: Boolean): Boolean =
        (names.isEmpty() && !untagged) || (untagged && of(pkg).isEmpty()) || names.any { has(pkg, it) }

    /** Those of [names] that are tags here, in the order of [tags]: a name may come from the settings of another phone. */
    fun known(names: Collection<String>): List<Tag> = names.mapNotNullTo(HashSet()) { find(it) }.let { have -> if (have.isEmpty()) emptyList() else tags.filter { it in have } }

    /** Packages with at least one of the tags [names]; null if none of them is a tag here, which means «no limit». */
    fun withAny(names: Collection<String>): Set<String>? {
        val keys = known(names).mapTo(HashSet()) { Tags.key(it.name) }
        return if (keys.isEmpty()) null else apps.filterValues { e -> e.tags.any { Tags.key(it) in keys } }.keys
    }
}

/**
 * Creating, changing, assigning and merging tags, their names and colours, and their form in files. Functions that change a
 * [TagBook] return a new one. No Android dependencies, covered by unit tests.
 */
object Tags {
    private const val FORMAT = "AppShelf-tags"
    /** Separates names in a CSV cell, so a name cannot contain it. */
    private const val SEPARATOR = ';'
    const val MAX_NAME = 40

    /** Colours for new tags; each is readable as a dot and as a tint in light and dark themes. */
    val PALETTE = listOf(
        0xFFE53935, 0xFFD81B60, 0xFFF06292, 0xFF8E24AA, 0xFFBA68C8, 0xFF5E35B1, 0xFF3949AB, 0xFF1E88E5, 0xFF4FC3F7, 0xFF00ACC1,
        0xFF00897B, 0xFF43A047, 0xFF9CCC65, 0xFFC0CA33, 0xFFFDD835, 0xFFFFB300, 0xFFFB8C00, 0xFFF4511E, 0xFF8D6E63, 0xFF78909C,
    ).map { it.toInt() }

    /** What makes two names the same tag. */
    internal fun key(name: String) = name.lowercase()

    fun same(a: String, b: String): Boolean = key(a) == key(b)

    /** The [name] as it is stored: one line, without the separator and extra spaces; empty — not a name. */
    fun clean(name: String): String =
        ListFile.cut(name.replace(SEPARATOR, ' ').trim().replace(Regex("\\s+"), " "), MAX_NAME).trim()

    /** Names from a saved list: cleaned and without repeats. */
    fun clean(names: List<String>): List<String> = names.map { clean(it) }.filter { it.isNotEmpty() }.distinctBy { key(it) }

    /** A random colour that is not [used]: from the palette, and when it runs out, any other. */
    fun freshColor(used: Collection<Int>, random: Random = Random.Default): Int {
        PALETTE.filter { it !in used }.ifEmpty { null }?.let { return it.random(random) }
        // medium brightness in every channel: neither lost on a dark background nor on a light one
        while (true) {
            fun channel() = random.nextInt(0x40, 0xD0)
            val c = (0xFF shl 24) or (channel() shl 16) or (channel() shl 8) or channel()
            if (c !in used) return c
        }
    }

    /** For the screen: like a dictionary, the same way as apps in the list. */
    fun sorted(tags: List<Tag>): List<Tag> {
        val c = Collator.getInstance().apply { strength = Collator.SECONDARY }
        return tags.sortedWith { a, b -> c.compare(a.name, b.name) }
    }

    /** For files: the order does not depend on the phone's language. */
    private fun sortedNames(names: List<String>) = names.sortedWith(String.CASE_INSENSITIVE_ORDER)

    private fun TagEntry?.next(tags: List<String>, now: Long) = TagEntry(Entry.next(this, now), sortedNames(tags))

    /**
     * Add the tags of a settings file: new ones are created, those that are here already get the colour from the file, and
     * the category if the file has one for them. A category that the file gives to one tag is taken off another one here.
     */
    fun define(b: TagBook, saved: List<Tag>): TagBook {
        val colors = saved.associate { key(it.name) to it.color }
        val categories = saved.mapNotNull { t -> t.category?.let { key(t.name) to it } }.toMap()
        fun Tag.fromFile() = copy(color = colors[key(name)] ?: color, category = categories[key(name)] ?: category)
        val new = saved.filter { b.find(it.name) == null }.distinctBy { key(it.name) }
        return b.copy(tags = sorted(single((b.tags + new).map { it.fromFile() }, categories.keys)))
    }

    /** At most one tag for a category: of several, a tag named in [first] keeps it, otherwise the first one. */
    private fun single(tags: List<Tag>, first: Set<String> = emptySet()): List<Tag> {
        val owner = HashMap<Category, Tag>()
        for (t in tags.sortedByDescending { key(it.name) in first }) t.category?.let { owner.putIfAbsent(it, t) }
        return tags.map { if (it.category != null && owner[it.category] !== it) it.copy(category = null) else it }
    }

    /**
     * Apps of the [category] are from now on suggested for the tag [name]; a tag that had the category loses it. The
     * entries of the apps do not get newer: like the colour, the category is not in saved lists.
     */
    fun own(b: TagBook, name: String, category: Category): TagBook {
        val tag = b.find(name)?.takeIf { it.category != category } ?: return b
        return b.copy(tags = b.tags.map {
            when {
                it === tag -> it.copy(category = category)
                it.category == category -> it.copy(category = null)
                else -> it
            }
        })
    }

    /** The set of tag [names] after the tag [old] was renamed to [new] or, if it is null, deleted. */
    fun replaced(names: Set<String>, old: String, new: String?): Set<String> =
        if (names.none { same(it, old) }) names else names.filterNotTo(LinkedHashSet()) { same(it, old) }.apply { if (new != null) add(new) }

    /** Can [name] be given to the tag [old] (null — to a new one)? Not if it is empty or another tag has it. */
    fun canName(b: TagBook, old: String?, name: String): Boolean {
        val n = clean(name)
        return n.isNotEmpty() && b.find(n).let { it == null || (old != null && same(it.name, old)) }
    }

    /**
     * Create a tag ([old] is null) or give the tag [old] another name and colour; its category stays, so the renamed tag
     * is still the one that apps are suggested for. A name that cannot be used changes nothing.
     */
    fun put(b: TagBook, old: String?, name: String, color: Int, now: Long): TagBook {
        if (!canName(b, old, name)) return b
        if (old == null) return b.copy(tags = sorted(b.tags + Tag(clean(name), color)))
        val was = b.find(old) ?: return b
        val tag = Tag(clean(name), color, was.category)
        // the colour is not saved in lists, so only a new name makes the apps' entries newer
        val apps = if (was.name == tag.name) b.apps else b.apps.mapValues { (_, e) ->
            if (e.tags.none { same(it, old) }) e else e.next(e.tags.map { if (same(it, old)) tag.name else it }, now)
        }
        return TagBook(sorted(b.tags.map { if (it === was) tag else it }), apps)
    }

    /** Delete the tag: the apps stay, it is only taken off them. */
    fun delete(b: TagBook, name: String, now: Long): TagBook {
        val cleared = change(b, b.apps.keys, emptySet(), setOf(name), now)
        return cleared.copy(tags = b.tags.filterNot { same(it.name, name) })
    }

    /** Put the tags [add] on the apps [pkgs] and take [remove] off them; the entries of apps where nothing changes stay as they are. */
    fun change(b: TagBook, pkgs: Collection<String>, add: Set<String>, remove: Set<String>, now: Long): TagBook {
        val adding = add.mapNotNull { b.find(it)?.name }
        val apps = HashMap(b.apps)
        for (pkg in pkgs) {
            val old = b.apps[pkg]
            val before = old?.tags.orEmpty()
            val kept = before.filterNot { t -> remove.any { same(it, t) } }
            val after = kept + adding.filter { t -> kept.none { same(it, t) } }
            if (after.toSet() != before.toSet()) apps[pkg] = old.next(after, now)
        }
        return b.copy(apps = apps)
    }

    /** The apps [pkgs] without tags; the tags themselves stay. */
    fun clear(b: TagBook, pkgs: Collection<String>, now: Long): TagBook =
        change(b, pkgs, emptySet(), pkgs.flatMapTo(HashSet()) { b.apps[it]?.tags.orEmpty() }, now)

    /**
     * Put the tag [name] on the apps [pkgs], which have none, as a guess: without a date, so that in a merge any tags with
     * a date win. An app whose tags were removed keeps the date of that, or an older list would bring them back.
     */
    fun guess(b: TagBook, pkgs: Collection<String>, name: String): TagBook {
        val tag = b.find(name)?.name ?: return b
        return b.copy(apps = b.apps + pkgs.associateWith { pkg -> TagEntry(b.apps[pkg]?.let { it.updated + 1 } ?: 0, listOf(tag)) })
    }

    /**
     * Load the tags of a saved list, see [Entry.merge]. Tags that this phone does not have yet are created with a fresh colour,
     * but only if an app gets them: a list from before a tag was deleted must not bring it back empty.
     */
    fun load(b: TagBook, list: Map<String, TagEntry>, random: Random = Random.Default): TagBook {
        val merged = Entry.merge(b.apps, list)
        val won = merged.filter { (pkg, e) -> b.apps[pkg] != e }
        if (won.isEmpty()) return b
        val tags = ArrayList(b.tags)
        for (n in clean(won.values.flatMap { it.tags }))
            if (tags.none { same(it.name, n) }) tags += Tag(n, freshColor(tags.map { it.color }, random))
        val book = TagBook(sorted(tags), merged)
        // the same tag may be spelled differently in the list
        return book.copy(apps = merged + won.mapValues { (_, e) -> e.copy(tags = sortedNames(clean(e.tags).map { book.find(it)!!.name })) })
    }

    // ---------- files ----------

    /** Names in one CSV cell: «Chat; Work». */
    fun cell(names: List<String>): String = names.joinToString("$SEPARATOR ")
    fun parseCell(cell: String): List<String> = clean(cell.split(SEPARATOR))
    /** Would all the names in this [cell] still be there after reading and writing it? */
    fun keeps(cell: String): Boolean = parseCell(cell) == cell.split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }

    fun names(arr: JSONArray?): List<String> =
        if (arr == null) emptyList() else clean((0 until arr.length()).map { arr.optString(it) })

    /** For tags.json and the settings file. A tag without a category is written as before there were categories. */
    fun tagsJson(tags: List<Tag>) = JSONArray().apply {
        for (t in tags) put(JSONObject().put("name", t.name).put("color", t.color).apply { t.category?.let { put("category", it.id) } })
    }

    /** A category that this version does not know is left out: the tag itself stays. */
    fun parseTags(arr: JSONArray?): List<Tag> = if (arr == null) emptyList() else single((0 until arr.length()).map { i ->
        arr.getJSONObject(i).let { Tag(clean(it.getString("name")), it.getInt("color"), Category.byId(it.optString("category"))) }
    }.filter { it.name.isNotEmpty() })

    /** Which apps have the tags, with dates; also entries without tags: they say that the tags were removed. */
    fun appsJson(apps: Map<String, TagEntry>) = JSONObject().apply {
        for (pkg in apps.keys.sorted()) {
            val e = apps.getValue(pkg)
            put(pkg, JSONObject().put("updated", e.updated).put("tags", JSONArray(e.tags)))
        }
    }

    fun parseApps(o: JSONObject?): Map<String, TagEntry> = if (o == null) emptyMap() else o.keys().asSequence().associateWith { pkg ->
        o.getJSONObject(pkg).let { TagEntry(it.optLong("updated"), names(it.optJSONArray("tags"))) }
    }

    fun write(b: TagBook): String = JSONObject().put("format", FORMAT).put("version", 1)
        .put("tags", tagsJson(b.tags)).put("apps", appsJson(b.apps)).toString(2) + "\n"

    fun parse(text: String): TagBook {
        if (text.isBlank()) return TagBook()
        val o = JSONObject(text)
        require(o.optString("format") == FORMAT) { "not AppShelf tags" }
        return TagBook(parseTags(o.optJSONArray("tags")), parseApps(o.optJSONObject("apps")))
    }
}
