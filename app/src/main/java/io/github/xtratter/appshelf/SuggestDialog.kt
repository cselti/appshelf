package io.github.xtratter.appshelf

import android.app.AlertDialog
import android.content.Context
import android.widget.LinearLayout
import android.widget.ScrollView
import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help

/**
 * The window «Suggested tags»: for the apps of this phone that have no tags, a tag by the kind of app ([Suggest]). The
 * user sees which tags there would be and can take apps out; nothing is created or assigned before «Add».
 */
object SuggestDialog {
    /** The names of the categories in the language of the phone: new tags get them. */
    fun names(ctx: Context): Map<Category, String> = Category.entries.associateWith { ctx.getString(title(it)) }

    private fun title(c: Category) = when (c) {
        Category.GAMES -> R.string.cat_games
        Category.MUSIC -> R.string.cat_music
        Category.VIDEO -> R.string.cat_video
        Category.PHOTOS -> R.string.cat_photos
        Category.SOCIAL -> R.string.cat_social
        Category.NEWS -> R.string.cat_news
        Category.MAPS -> R.string.cat_maps
        Category.PRODUCTIVITY -> R.string.cat_productivity
        Category.ACCESSIBILITY -> R.string.cat_accessibility
    }

    /** What can be suggested now: for the visible apps of this phone, so nothing while a saved list is open. */
    fun found(a: MainActivity): List<Suggestion> {
        val apps = a.installed?.takeIf { a.restore == null } ?: return emptyList()
        return Suggest.of(TagStore.book(a), ListFile.sorted(a.visible(apps)), names(a))
    }

    /** [done] is called when the window is closed with a button, after the tags were added or not. */
    fun show(a: MainActivity, done: () -> Unit = {}) {
        val kit = DialogKit(a)
        val found = found(a)
        /** Apps that the user has taken out, by the category of their suggestion. */
        val skipped = HashMap<Category, Set<String>>()
        fun chosen() = found.map { s -> s.copy(apps = s.apps.filter { it.pkg !in skipped[s.category].orEmpty() }) }

        val box = TagDialogs.box(kit, a.getString(R.string.sg_title), a.getString(R.string.sg_text))
        val rows = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        box.addView(rows, kit.gap(6f))
        val dialog = AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.sg_add) { _, _ -> TagDialogs.assign(a, done) { b, now -> Suggest.apply(b, chosen(), now) } }
            .setNegativeButton(android.R.string.cancel) { _, _ -> done() }
            .create()

        fun fill() {
            rows.removeAllViews()
            val now = chosen()
            for ((s, left) in found.zip(now)) {
                val n = left.apps.size
                rows.addView(TagDialogs.row(kit, s.tag.name, s.tag.color) {
                    // on top of this window, so that what was taken out of the other tags is not lost
                    SelectDialog.show(a, s.apps, skipped[s.category].orEmpty(), a.getString(R.string.sg_apps_title, s.tag.name), R.string.sg_apps_count) {
                        skipped[s.category] = it
                        fill()
                    }
                }.apply {
                    addView(kit.label(n.toString(), 15f).apply { setPadding(kit.px(12f), 0, 0, 0) })
                    Help.attach(this, R.string.sg_title, R.string.h_suggest)
                    // a tag without apps will not be created
                    alpha = if (n == 0) 0.45f else 1f
                })
            }
            Haptics.attachAll(rows)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = now.any { it.apps.isNotEmpty() }
        }
        dialog.show()
        Ui.glassDialog(dialog)
        fill()
    }
}
