package io.github.xtratter.appshelf

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The table of F-Droid's categories on this phone (files/fdroid-categories.txt). It is not in the APK: [download] gets
 * it from the repository, and only when the user has asked for it. The table is the same for everybody, so the request
 * says nothing about the apps of this phone.
 */
object FdroidCategories {
    const val URL_TABLE = "https://raw.githubusercontent.com/cselti/appshelf/main/data/categories.txt"
    /** More than this cannot be a table: do not read on. */
    private const val MAX_BYTES = 4 * 1024 * 1024

    private var table: Map<String, Category>? = null
    private var day: String? = null

    private fun file(ctx: Context) = File(ctx.filesDir, "fdroid-categories.txt")

    private fun load(ctx: Context) {
        if (table != null) return
        val text = runCatching { file(ctx).takeIf { it.exists() }?.readText() }.getOrNull()
        table = text?.let { runCatching { FdroidTable.parse(it) }.getOrNull() } ?: emptyMap()
        day = text?.let { FdroidTable.day(it) }.orEmpty()
    }

    /** The category of the apps that the table knows; empty before the first download. */
    @Synchronized
    fun table(ctx: Context): Map<String, Category> { load(ctx); return table.orEmpty() }

    /** The day of F-Droid's index that the table on this phone is of; empty — there is no table. */
    @Synchronized
    fun day(ctx: Context): String { load(ctx); return day.orEmpty() }

    @Synchronized
    fun remove(ctx: Context) {
        file(ctx).delete()
        table = emptyMap(); day = ""
        Prefs(ctx).fdroidEtag = ""
    }

    /**
     * Get the table. False — the server has no newer one (ETag), the one here stays. Something that is not a table is not
     * kept. Blocks: call it from a worker thread, and only after the user's tap.
     */
    fun download(ctx: Context): Boolean {
        val p = Prefs(ctx)
        val c = URL(URL_TABLE).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 30_000
        if (p.fdroidEtag.isNotEmpty() && file(ctx).exists()) c.setRequestProperty("If-None-Match", p.fdroidEtag)
        try {
            when (val code = c.responseCode) {
                304 -> return false
                in 200..299 -> {
                    val bytes = c.inputStream.use { it.readNBytesCompat(MAX_BYTES) }
                    val text = bytes.toString(Charsets.UTF_8)
                    val parsed = FdroidTable.parse(text)   // not a table: an exception, the old one stays
                    if (parsed.isEmpty()) throw IOException("the table is empty")
                    synchronized(this) {
                        if (!writeSafely(file(ctx), text)) throw IOException("the table could not be saved")
                        table = parsed
                        day = FdroidTable.day(text)
                    }
                    p.fdroidEtag = c.getHeaderField("ETag").orEmpty()
                    return true
                }
                else -> throw WebDav.HttpError(code, c.responseMessage.orEmpty())
            }
        } finally {
            c.disconnect()
        }
    }

    /** Up to [max] bytes of the stream; one more byte than that is an error, not a cut-off table. */
    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("the file is too large to be a table")
        }
        return out.toByteArray()
    }
}
