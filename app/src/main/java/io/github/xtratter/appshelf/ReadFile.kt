package io.github.xtratter.appshelf

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** The file was there when the files were listed, but is not any more. */
internal class Gone : IOException("gone")

/** No list, settings or links are that large, and reading it could end the app. */
internal class TooLarge : IOException("too large")

/** The file could be read, but what is in it is not a list of AppShelf. */
internal class NotAList : Exception("not a list")

/** As much as the WebDAV client takes, too. */
internal const val MAX_FILE = 32 * 1024 * 1024

/** All bytes, if there are not more than [max]. */
internal fun InputStream.readLimited(max: Int = MAX_FILE): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (true) {
        val n = read(buf)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > max) throw TooLarge()
        out.write(buf, 0, n)
    }
}

/** [ListFile.read] that says with its exceptions what is wrong. */
internal fun readList(text: String): Snapshot = try {
    ListFile.read(text).also { if (it.apps.isEmpty()) throw NotAList() }
} catch (e: OutOfMemoryError) {
    throw TooLarge()
} catch (e: NotAList) {
    throw e
} catch (e: Exception) {
    throw NotAList()
}

/** The older lists of this phone in a place: those that could be read, and how many are [damaged]. */
internal class Versions(val lists: List<Snapshot>, val damaged: Int)

/** A list of all apps of a phone: not a selection the user put there. */
internal val PlaceFile.isFullList get() = name.endsWith(".json", true) && !ListFile.isSelection(name)

/**
 * The versions of the list of this phone, the last 40. A damaged one is left out. If one cannot be read now, it throws: without it, an event could
 * get a wrong date, which never changes again ([History.merge]).
 */
internal fun Place.versions(): Versions {
    val lists = ArrayList<Snapshot>()
    var damaged = 0
    for (f in mine().filter { it.isFullList }.sortedBy { it.name }.takeLast(40)) {
        val text = try { read(f) } catch (e: Gone) { continue }   // deleted since, as a version too many
        try { lists += readList(text) } catch (e: NotAList) { damaged++ }
    }
    return Versions(lists, damaged)
}

/** Of several [files] of one phone the newest in each place: their dates can only be compared within a place, see [newestList]. */
internal fun newestInEach(files: List<Pair<Place, PlaceFile>>): List<Pair<Place, PlaceFile>> =
    files.groupBy { it.first }.map { (_, own) -> own.maxBy { it.second.modified } }

/**
 * Read all [files] and take the list that was made last, with its place. The date in the list is exact, while that of a file may be from another
 * clock, and in a name there is the local time of the phone. What cannot be read is left out, unless nothing is left: then the first error is thrown.
 */
internal fun newestList(files: List<Pair<Place, PlaceFile>>): Triple<Place, PlaceFile, String> {
    val read = files.map { (place, f) -> runCatching { Triple(place, f, place.read(f)).let { it to readList(it.third).created } } }
    return read.mapNotNull { it.getOrNull() }.maxByOrNull { it.second }?.first ?: throw read.first().exceptionOrNull()!!
}
