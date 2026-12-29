package io.github.xtratter.appshelf

/**
 * Where an opened list came from, so that edits can be written back.
 * [format] is what to write there; null means the file must not be rewritten in place (see [ListFile.ownFormat]).
 */
sealed interface ListOrigin {
    val name: String
    val format: Format?

    /** A document opened with the system picker. */
    data class File(val uri: String, override val name: String, override val format: Format?) : ListOrigin

    /** A file on the WebDAV server, [path] is relative to the main folder. */
    data class Server(val path: String, override val format: Format?) : ListOrigin {
        override val name get() = path.substringAfterLast('/')
    }

    /** For the saved state of the screen. */
    fun encode(): List<String> = when (this) {
        is File -> listOf("file", format?.name.orEmpty(), uri, name)
        is Server -> listOf("server", format?.name.orEmpty(), path)
    }

    companion object {
        fun decode(v: List<String>?): ListOrigin? {
            if (v == null || v.size < 3) return null
            val format = Format.entries.firstOrNull { it.name == v[1] }
            return when (v[0]) {
                "file" -> File(v[2], v.getOrElse(3) { "" }, format)
                "server" -> Server(v[2], format)
                else -> null
            }
        }
    }
}

/** Adding apps to a saved list and removing them. No Android dependencies, covered by unit tests. */
object ListEdit {
    /** What to offer in the checklist: apps of the [list] and the [installed] ones; for an app in both, the saved entry. */
    fun candidates(list: List<AppInfo>, installed: List<AppInfo>): List<AppInfo> =
        ListFile.sorted((list + installed).distinctBy { it.pkg })

    /**
     * The list [s] without the [excluded] packages and with those [installed] apps that are not excluded.
     * Everything not mentioned in [excluded] stays, so entries hidden from the checklist (system apps) are not lost.
     * Links and notes: the newer of the saved ones and the user's own ([mine]). Tags of apps that were in the list stay
     * as they are there, so that this phone's tags do not get into a list from somebody else: the user's own ([myTags])
     * are only for added apps and for those tagged after the list was opened ([opened]).
     */
    fun apply(s: Snapshot, installed: List<AppInfo>, excluded: Set<String>, mine: Map<String, LinkEntry>,
              myTags: Map<String, TagEntry> = emptyMap(), opened: Long = Long.MAX_VALUE): Snapshot {
        val apps = candidates(s.apps, installed).filter { it.pkg !in excluded }
        val pkgs = apps.mapTo(HashSet()) { it.pkg }
        val before = s.apps.mapTo(HashSet()) { it.pkg }
        val newTags = myTags.filter { (pkg, e) -> pkg !in before || e.updated >= opened }
        return s.copy(apps = apps, links = Links.merge(s.links, mine).filterKeys { it in pkgs },
            tags = Tags.merge(s.tags, newTags).filterKeys { it in pkgs })
    }

    /** Suggested name for a copy: «AppShelf-2026-11-13.csv» → «AppShelf-2026-11-13-edited.json». */
    fun copyName(origin: ListOrigin?): String {
        val stem = origin?.name.orEmpty().substringBeforeLast('.').removeSuffix("-edited").ifEmpty { "AppShelf" }
        return "$stem-edited.${Format.JSON.ext}"
    }
}
