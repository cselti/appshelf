package io.github.xtratter.appshelf

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Moving the settings of AppShelf: to a file, the WebDAV server (settings.json in the folder of this phone) or the folder of the local backup.
 * The WebDAV password goes along only if the user has chosen so, and only encrypted with a passphrase ([Passphrase]). Old files with the
 * password as plain text (before 1.37.2) can still be read.
 */
object SettingsIO {
    private const val FORMAT = "AppShelf-settings"
    const val DAV_FILE = "settings.json"

    /** Есть ли в файле пароль, зашифрованный фразой (тогда при восстановлении фразу нужно спросить). */
    fun needsPassphrase(text: String): Boolean = try { JSONObject(text).has("davPasswordEnc") } catch (e: Exception) { false }

    /** [passphrase] не null — положить в файл пароль WebDAV, зашифрованный этой фразой. */
    fun write(ctx: Context, passphrase: String?): String {
        val p = Prefs(ctx)
        val values = JSONObject()
        for ((k, v) in p.exportMap()) values.put(k, JSONObject().apply {
            when (v) {
                is Boolean -> { put("t", "b"); put("v", v) }
                is Int -> { put("t", "i"); put("v", v) }
                is Long -> { put("t", "l"); put("v", v) }
                is Set<*> -> { put("t", "set"); put("v", JSONArray(v.map { it.toString() }.sorted())) }
                else -> { put("t", "s"); put("v", v.toString()) }
            }
        })
        return JSONObject().apply {
            put("format", FORMAT); put("version", 1)
            put("device", Apps.device(ctx))
            put("created", System.currentTimeMillis())
            put("settings", values)
            // also which apps have the tags: a saved list knows it only for its own apps
            val book = TagStore.book(ctx)
            put("tags", Tags.tagsJson(book.tags)); put("tagApps", Tags.appsJson(book.apps))
            if (passphrase != null && p.davPass.isNotEmpty()) put("davPasswordEnc", Passphrase.encrypt(p.davPass, passphrase))
        }.toString(2) + "\n"
    }

    /**
     * What was applied: [pass] — the file had a WebDAV password; [tags] is false if the tags could not be written; [forgotten] — the password of
     * this phone was for another server and is gone.
     */
    class Applied(val pass: Boolean, val tags: Boolean, val forgotten: Boolean = false)

    /** Is the password for [url] and [user] still the right one after settings with [newUrl] and [newUser]? It must not be sent to another server. */
    fun sameLogin(url: String, user: String, newUrl: String, newUser: String): Boolean =
        url.trim().trimEnd('/') == newUrl.trim().trimEnd('/') && user.trim() == newUser.trim()

    /**
     * How many versions to keep after restoring [restored]: where lists are kept already ([inUse]), not fewer than now ([own]), or the next
     * save would delete the others. The user can still choose fewer.
     */
    fun versions(own: Int, restored: Int, inUse: Boolean): Int = if (inUse) maxOf(own, restored) else restored

    /**
     * Parse and apply. An encrypted password needs the [passphrase]; if it is wrong, [Passphrase.Wrong] is thrown before
     * anything is changed.
     */
    fun apply(ctx: Context, text: String, passphrase: String? = null): Applied {
        val o = JSONObject(text)
        require(o.optString("format") == FORMAT) { "not AppShelf settings" }
        val encrypted = o.optJSONObject("davPasswordEnc")?.let { Passphrase.decrypt(it, passphrase ?: throw Passphrase.Wrong()) }
        val vals = o.getJSONObject("settings")
        val m = LinkedHashMap<String, Any>()
        for (k in vals.keys()) {
            val e = vals.getJSONObject(k)
            m[k] = when (e.optString("t")) {
                "b" -> e.getBoolean("v")
                "i" -> e.getInt("v")
                "l" -> e.getLong("v")
                "set" -> e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                else -> e.getString("v")
            }
        }
        // before anything is changed: the file may be damaged
        val tags = Tags.parseTags(o.optJSONArray("tags"))
        val tagApps = Tags.parseApps(o.optJSONObject("tagApps"))
        val p = Prefs(ctx)
        val url = m["dav_url"] as? String ?: p.davUrl
        val had = p.davPass.isNotEmpty()
        val same = sameLogin(p.davUrl, p.davUser, url, m["dav_user"] as? String ?: p.davUser)
        if (had && !same) p.davPass = ""   // before the new address is there: a sync may be running
        (m["local_keep"] as? Int)?.let { m["local_keep"] = versions(p.localKeep, it, LocalBackup.target(p) != null) }
        (m["dav_keep"] as? Int)?.let { m["dav_keep"] = versions(p.davKeep, it, p.davUrl.isNotBlank()) }
        p.importMap(m)
        val tagsOk = TagStore.change(ctx) { b, _ -> Tags.load(Tags.define(b, tags), tagApps) }
        if (encrypted != null) { p.davPass = encrypted; return Applied(true, tagsOk) }
        if (o.has("davPassword")) { p.davPass = o.optString("davPassword", ""); return Applied(true, tagsOk) }   // an old file, plain text password
        return Applied(false, tagsOk, forgotten = had && !same && url.isNotBlank())
    }

    /** Save the settings of this phone in the [place]; returns the message for the user. Only in the background. */
    internal fun save(ctx: Context, place: Place, passphrase: String?): String =
        place.saveSettings(write(ctx, passphrase)).also { Prefs(ctx).settingsSaved = System.currentTimeMillis() }
}
