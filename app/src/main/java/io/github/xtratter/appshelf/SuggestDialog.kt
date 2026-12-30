package io.github.xtratter.appshelf

import android.app.AlertDialog
import android.content.Context
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
        Category.TOOLS -> R.string.cat_tools
        Category.FINANCE -> R.string.cat_finance
        Category.SHOPPING -> R.string.cat_shopping
        Category.HEALTH -> R.string.cat_health
        Category.EDUCATION -> R.string.cat_education
        Category.BOOKS -> R.string.cat_books
        Category.TRAVEL -> R.string.cat_travel
        Category.FOOD -> R.string.cat_food
        Category.WEATHER -> R.string.cat_weather
        Category.SPORTS -> R.string.cat_sports
        Category.LIFESTYLE -> R.string.cat_lifestyle
        Category.DESIGN -> R.string.cat_design
        Category.VEHICLES -> R.string.cat_vehicles
        Category.PERSONALIZATION -> R.string.cat_personalization
        Category.SECURITY -> R.string.cat_security
        Category.DEVELOPMENT -> R.string.cat_development
        Category.INTERNET -> R.string.cat_internet
        Category.MEDIA -> R.string.cat_media
    }

    /**
     * What kind an app is, with all that is known on this phone. The link catalog first: there a person has set it for
     * this very app. Then the table of F-Droid, then the answer of Google Play, and last what Android has itself.
     */
    fun kind(ctx: Context): (AppInfo) -> Category? {
        val catalog = LinkStore.catalogCategories(ctx)
        val fdroid = FdroidCategories.table(ctx)
        return Suggest.first({ catalog[it.pkg] }, { fdroid[it.pkg] }, PlayCategory.kind(PlayCategories.answers(ctx)))
    }

    /** What can be suggested now: for the visible apps of this phone, so nothing while a saved list is open. */
    fun found(a: MainActivity): List<Suggestion> {
        val apps = a.installed?.takeIf { a.restore == null } ?: return emptyList()
        return Suggest.of(TagStore.book(a), ListFile.sorted(a.visible(apps)), names(a), kind(a))
    }

    /** What was taken out when the user went on to the window of Google Play or F-Droid; [again] brings it back. */
    private var kept: Map<Category, Set<String>> = emptyMap()

    /** The window as it was before the user went to the one of Google Play or F-Droid. */
    fun again(a: MainActivity) = show(a, kept) { TagDialogs.manage(a) }

    /**
     * [without] are apps to take out from the start, by the category of their suggestion. [done] is called when the window
     * is closed with a button, after the tags were added or not.
     */
    fun show(a: MainActivity, without: Map<Category, Set<String>> = emptyMap(), done: () -> Unit = {}) {
        val kit = DialogKit(a)
        val found = found(a)
        /** Apps that the user has taken out, by the category of their suggestion. */
        val skipped = HashMap(without)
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
                // «+» as in «+ New tag»: without it, the apps go into a tag that the user has already
                rows.addView(TagDialogs.row(kit, if (s.new) "+ " + s.tag.name else s.tag.name, s.tag.color) {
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
            if (found.isEmpty()) rows.addView(kit.label(a.getString(R.string.sg_none), color = Ui.TEXT3, top = 6f))
            // others know more kinds of apps, but only if the user asks them
            fun ask(line: String, title: Int, help: Int, open: () -> Unit) = rows.addView(TagDialogs.row(kit, line, null) {
                kept = HashMap(skipped)
                dialog.dismiss()
                open()
            }.apply {
                (getChildAt(0) as TextView).maxLines = 3
                Help.attach(this, title, help)
            })
            val play = PlayDialog.line(a)
            val fdroid = FdroidDialog.line(a)
            if (found.isNotEmpty() && (play != null || fdroid != null)) rows.addView(kit.divider())
            if (play != null) ask(play, R.string.pl_title, R.string.h_play) { PlayDialog.open(a) }
            if (fdroid != null) ask(fdroid, R.string.fd_title, R.string.h_fdroid) { FdroidDialog.open(a) }
            Haptics.attachAll(rows)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = now.any { it.apps.isNotEmpty() }
        }
        dialog.show()
        Ui.glassDialog(dialog)
        fill()
    }
}
