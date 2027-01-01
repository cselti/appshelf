package io.github.xtratter.appshelf

import android.app.AlertDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The lists in a [Place], on the server or in the folder of the local backup: choose the phone and the file, and open it in restore mode. */
object ServerLists {
    /** The lists of one [phone], the newest first; without a name: files that do not say whose they are. */
    internal class Group(val phone: String, val files: List<PlaceFile>)

    /** By phone, the one with the newest list first, and last the files that do not say whose they are. */
    internal fun groups(files: List<PlaceFile>): List<Group> = files.groupBy { it.phone }
        .map { (phone, own) -> Group(phone, own.sortedWith(compareByDescending<PlaceFile> { it.modified }.thenByDescending { it.name })) }
        .sortedWith(compareBy<Group> { it.phone.isEmpty() }.thenByDescending { it.files.first().modified })

    /** Выбор телефона; если он один — сразу его списки. */
    internal fun pickGroup(a: MainActivity, place: Place, groups: List<Group>, fmt: SimpleDateFormat, opened: () -> Unit) {
        if (groups.size == 1) return pickFile(a, place, groups[0], fmt, opened)
        val items = groups.map { g ->
            val newest = g.files.first().modified.takeIf { it > 0 }?.let { a.getString(R.string.dav_newest, fmt.format(Date(it))) }
            listOfNotNull(g.phone.ifEmpty { a.getString(R.string.dav_root_files) },
                a.resources.getQuantityString(R.plurals.versions, g.files.size, g.files.size), newest).joinToString(" · ")
        }.toTypedArray()
        AlertDialog.Builder(a)
            .setTitle(if (place is FolderPlace) R.string.fp_phones else R.string.dav_pick_device)
            .setItems(items) { _, i -> pickFile(a, place, groups[i], fmt, opened) }
            .setNegativeButton(R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }

    /**
     * Open a list from the [place], from the page «Restore». [done] is called when the lists are there to choose from or it has failed;
     * false — the user does not wait for them any more, so no window is opened.
     */
    internal fun open(a: MainActivity, place: Place, done: () -> Boolean) {
        Thread {
            val r = try { groups(place.lists()) } catch (e: Exception) { e }
            a.ui {
                if (!done()) return@ui
                when {
                    r is Exception -> SyncDialog.failed(a, if (place is FolderPlace) R.string.rs_open_folder else R.string.sv_r_list_server, place, r)
                    (r as List<*>).isEmpty() -> android.widget.Toast.makeText(a, R.string.dav_no_files, android.widget.Toast.LENGTH_LONG).show()
                    else -> @Suppress("UNCHECKED_CAST") pickGroup(a, place, r as List<Group>,
                        SimpleDateFormat("EEE, d MMM, HH:mm", Locale.getDefault())) {}
                }
            }
        }.start()
    }

    /** Choose one of the lists, the newest first; it is opened in restore mode. */
    private fun pickFile(a: MainActivity, place: Place, g: Group, fmt: SimpleDateFormat, opened: () -> Unit) {
        val files = g.files
        val items = files.map { f ->
            listOfNotNull(f.name, f.modified.takeIf { it > 0 }?.let { fmt.format(Date(it)) },
                f.size.takeIf { it > 0 }?.let { android.text.format.Formatter.formatShortFileSize(a, it) }).joinToString(" · ")
        }.toTypedArray()
        AlertDialog.Builder(a)
            .setTitle(g.phone.ifEmpty { a.getString(if (place is FolderPlace) R.string.dav_root_files else R.string.dav_pick) })
            .setItems(items) { _, i ->
                Thread {
                    var origin: ListOrigin? = null
                    val snap = try {
                        val text = place.read(files[i])
                        origin = place.origin(files[i], ListFile.ownFormat(text))
                        ListFile.read(text)
                    } catch (e: Exception) { e }
                    a.ui {
                        if (snap is Snapshot && snap.apps.isNotEmpty()) { opened(); a.showSnapshot(snap, origin) }
                        else android.widget.Toast.makeText(a, if (snap is Exception && snap !is IllegalArgumentException &&
                                snap !is org.json.JSONException) place.error(snap) else a.getString(R.string.open_failed),
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
            .setNeutralButton(R.string.hi_compare_short) { _, _ ->
                // compare this phone with the newest list of the chosen folder; a saved selection is not the whole list
                val newest = files.firstOrNull { !ListFile.isSelection(it.name) } ?: files.first()
                PhoneCompare.with(a, g.phone.ifEmpty { a.getString(R.string.dav_root_files) }, place, newest)
            }
            .setNegativeButton(R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }
}
