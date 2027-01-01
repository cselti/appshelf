package io.github.xtratter.appshelf

import io.github.xtratter.appshelf.History.Event
import io.github.xtratter.appshelf.History.Kind.INSTALLED
import io.github.xtratter.appshelf.History.Kind.UNINSTALLED
import io.github.xtratter.appshelf.History.Kind.UPDATED
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.random.Random

class HistoryTest {
    private val play = "com.android.vending"
    private val hour = 60 * 60 * 1000L
    private val now = 1000 * hour

    private fun app(version: String = "1.0", code: Long = 10, installed: Long = 100 * hour, updated: Long = installed, pkg: String = "tg", label: String = "Telegram") =
        AppInfo(label, pkg, version, code, installer = play, firstInstall = installed, lastUpdate = updated)

    private fun known(vararg apps: AppInfo) = apps.associateBy { it.pkg }
    private fun look(known: Map<String, AppInfo>, vararg apps: AppInfo, gone: Map<String, Long> = emptyMap()) = History.look(known, apps.toList(), gone, now)

    /** What the tests are about, without the names and the store. An uninstall known only from the next install is 1 ms before it. */
    private fun short(e: Event) = "${e.kind} ${e.oldVersion}>${e.version} @${(e.time + 1) / hour}" + if (e.noticed) "?" else ""
    private fun List<Event>.short() = map(::short)

    @Test fun aNewAppHasTheInstallDateOfAndroid() {
        val e = look(emptyMap(), app()).single()
        assertEquals(Event(INSTALLED, "tg", "Telegram", 100 * hour, version = "1.0", code = 10, installer = play), e)
        assertEquals(Source.PLAY, e.source)
    }

    @Test fun theFirstVersionOfAnUpdatedAppIsNotKnown() {
        assertEquals(listOf("INSTALLED > @100", "UPDATED >1.1 @200"), look(emptyMap(), app("1.1", 11, updated = 200 * hour)).short())
        // two dates of one installation may differ a little
        assertEquals(listOf("INSTALLED >1.0 @100"), look(emptyMap(), app(updated = 100 * hour + 5_000)).short())
    }

    @Test fun anUpdateHasBothVersions() {
        val e = look(known(app()), app("1.2", 12, updated = 300 * hour)).single()
        assertEquals("UPDATED 1.0>1.2 @300", short(e))
        assertEquals(10L to 12L, e.oldCode to e.code)
        // the same name with another number, and an older version
        assertEquals(listOf("UPDATED 1.0>1.0 @300"), look(known(app()), app("1.0", 11, updated = 300 * hour)).short())
        assertEquals(listOf("UPDATED 1.0>0.9 @300"), look(known(app()), app("0.9", 9, updated = 300 * hour)).short())
        // Android has no new date for it
        assertEquals(listOf("UPDATED 1.0>1.2 @1000?"), look(known(app()), app("1.2", 12)).short())
    }

    @Test fun nothingNewIsNoEvent() {
        assertEquals(emptyList<Event>(), look(known(app()), app()))
        assertEquals("the same version again", emptyList<Event>(), look(known(app()), app(updated = 300 * hour)))
        assertEquals("another name", emptyList<Event>(), look(known(app()), app().copy(label = "Телеграм")))
        // versionless apps exist, and must not be found again each time
        val none = app("", 0, updated = 300 * hour)
        assertEquals(emptyList<Event>(), look(known(none), none))
    }

    @Test fun aMissingAppWasUninstalledAtAnUnknownTime() {
        assertEquals(listOf("UNINSTALLED >1.0 @1000?"), look(known(app())).short())
    }

    @Test fun aReinstallBetweenTwoLooksIsBoth() {
        val found = look(known(app()), app("1.1", 11, installed = 400 * hour))
        assertEquals(listOf("UNINSTALLED >1.0 @400?", "INSTALLED >1.1 @400"), found.short())
        assertEquals("their order must not depend on how they are stored", true, found[0].time < found[1].time)
        val updated = look(known(app()), app("1.2", 12, installed = 400 * hour, updated = 500 * hour))
        assertEquals(listOf("UNINSTALLED >1.0 @400?", "INSTALLED > @400", "UPDATED >1.2 @500"), updated.short())
    }

    @Test fun anAppMayComeBackWithItsOldDate() {
        // its data was kept, or it was archived
        assertEquals(listOf("INSTALLED >1.0 @700"), look(emptyMap(), app(updated = 700 * hour), gone = mapOf("tg" to 600 * hour)).short())
        assertEquals(listOf("INSTALLED >1.0 @1000?"), look(emptyMap(), app(), gone = mapOf("tg" to 600 * hour)).short())
        // as usual
        assertEquals(listOf("INSTALLED >1.0 @700"), look(emptyMap(), app(installed = 700 * hour), gone = mapOf("tg" to 600 * hour)).short())
    }

    @Test fun anAppThatWasMissingAtTheLastLookHasComeBack() {
        fun back(a: AppInfo) = History.look(emptyMap(), listOf(a), emptyMap(), now, looked = 600 * hour).short()
        // as before, but its entries were deleted: the old install must not appear again
        assertEquals(listOf("INSTALLED >1.0 @700"), back(app(updated = 700 * hour)))
        assertEquals(listOf("INSTALLED >1.0 @1000?"), back(app()))
        assertEquals(listOf("INSTALLED >1.0 @650"), back(app(installed = 650 * hour)))
        // installed while the last look was at work
        val then = 600 * hour - 5_000
        assertEquals(then, History.look(emptyMap(), listOf(app(installed = then)), emptyMap(), now, looked = 600 * hour).single().time)
    }

    // ---------- what a look writes ----------

    private fun find(known: Map<String, AppInfo>, list: List<AppInfo>, phone: List<AppInfo>) =
        History.find(known, list, emptyMap(), now, 0) { pkg -> phone.firstOrNull { it.pkg == pkg }?.lastUpdate }

    @Test fun aLookWritesWhatHasChanged() {
        val new = app("1.1", 11, updated = 300 * hour)
        val zoom = app(pkg = "zoom")
        assertEquals(History.Found(look(known(app(), zoom), new), listOf(new), listOf("zoom"), 0), find(known(app(), zoom), listOf(new), listOf(new)))
        assertEquals(History.Found(emptyList(), emptyList(), emptyList(), 0), find(known(app()), listOf(app()), listOf(app())))
        // a new name is kept, without an entry
        val renamed = app(label = "Telegram X")
        assertEquals(History.Found(emptyList(), listOf(renamed), emptyList(), 0), find(known(app()), listOf(renamed), listOf(renamed)))
    }

    @Test fun anOldListChangesNothing() {
        val nothing = History.Found(emptyList(), emptyList(), emptyList(), 1)
        assertEquals("uninstalled meanwhile, and written", nothing, find(emptyMap(), listOf(app()), emptyList()))
        assertEquals("installed meanwhile, and written", nothing, find(known(app()), emptyList(), listOf(app())))
        val again = app(installed = 900 * hour)
        assertEquals("the same version installed again: no event, but the old date must not be written back", nothing, find(known(again), listOf(app()), listOf(again)))
    }

    @Test fun systemAppsAreLeftOut() {
        val chrome = app(pkg = "chrome").copy(system = true)
        assertEquals(emptyList<Event>(), look(emptyMap(), chrome))
        assertEquals(emptyList<Event>(), look(known(app()), app().copy(system = true)))
    }

    @Test fun androidReportsAnUninstall() {
        assertEquals("UNINSTALLED >1.0 @1000", short(History.removed("tg", app(), null, now)!!))
    }

    @Test fun theReportCorrectsALookThatWasFaster() {
        val noticed = look(known(app())).single().copy(id = 7)
        assertEquals(noticed.copy(noticed = false), History.removed("tg", null, noticed, now + 2_000))
        // but not one of last week: the app was installed again and nobody saw it
        val later = History.removed("tg", null, noticed, now + 200 * hour)!!
        assertEquals(Event(UNINSTALLED, "tg", "Telegram", now + 200 * hour), later)
        assertEquals("exact ones stay", 0L, History.removed("tg", null, noticed.copy(noticed = false), now + 2_000)!!.id)
        // the clock was read for the report before the look, which was faster to write, and a report may be late
        assertEquals(noticed.copy(noticed = false, time = now - 3), History.removed("tg", null, noticed, now - 3))
        assertEquals(noticed.copy(noticed = false), History.removed("tg", null, noticed, now + 90_000))
    }

    @Test fun anUnseenAppHasOnlyItsPackage() {
        assertEquals(Event(UNINSTALLED, "org.tried", "org.tried", now), History.removed("org.tried", null, null, now))
    }

    @Test fun aLateReportAboutAnAppThatIsBack() {
        val back = app(installed = 999 * hour)
        val e = History.removed("tg", app(), null, now, back = back.firstInstall)!!
        assertEquals("UNINSTALLED >1.0 @999", short(e))
        assertEquals(listOf("INSTALLED >1.0 @999"), look(emptyMap(), back, gone = mapOf("tg" to e.time)).short())
        assertNull("a look has written both already", History.removed("tg", back, null, now, back = back.firstInstall))
    }

    // ---------- the window ----------

    @Test fun anAppThatAndroidKeptIsGoneForGood() {
        val archived = Event(UNINSTALLED, "tg", "Telegram", 300 * hour, noticed = true, version = "1.0", id = 7)
        // not installed in between: the entry gets the exact time, and no second one hides the dates before it
        assertEquals(archived.copy(time = now, noticed = false), History.removed("tg", null, archived, now, kept = true))
        assertNull("the user has deleted its history", History.removed("tg", null, null, now, kept = true))
        assertEquals("without that it was there again", 0L, History.removed("tg", null, archived, now)!!.id)
    }

    @Test fun aLookNotesWhatAndroidKeeps() {
        val phone = setOf("archived", "before", "forgotten")   // what Android still has without the APK
        fun app(pkg: String, noticed: Boolean) = AppInfo(pkg, pkg, uninstalled = 1, noticed = noticed)
        fun kept(before: Set<String>, missing: List<String>, gone: List<AppInfo>, onPhone: Set<String> = emptySet()) = History.kept(before, missing, gone, onPhone) { it in phone }
        assertEquals(setOf("archived"), kept(emptySet(), listOf("archived", "removed"), emptyList()))
        assertEquals("it stays noted", setOf("before"), kept(setOf("before"), emptyList(), emptyList()))
        assertEquals("until it is installed again", emptySet<String>(), kept(setOf("before"), emptyList(), emptyList(), setOf("before")))
        assertEquals("or gone for good", emptySet<String>(), kept(setOf("removed"), emptyList(), emptyList()))
        // from before there was this note: only an uninstall that Android has not reported can be one of these
        assertEquals(setOf("archived"), kept(emptySet(), emptyList(), listOf(app("archived", true), app("before", false))))
    }

    @Test fun aForgottenAppReturnsOnlyWhenItIsInstalled() {
        assertEquals(listOf("tg"), History.back(listOf("tg", "zoom", "late"), setOf("tg", "late", "other")) { it != "late" })
    }

    @Test fun anUninstallComesAfterDatesFromAWrongClock() {
        val ahead = app(installed = 5000 * hour)
        for (e in listOf(look(known(ahead)).single(), History.removed("tg", ahead, null, now)!!, History.removed("tg", null, Event(INSTALLED, "tg", "Telegram", 5000 * hour), now)!!)) {
            assertEquals(5000 * hour + 1 to true, e.time to e.noticed)
            assertEquals(listOf("tg"), History.gone(listOf(e, Event(INSTALLED, "tg", "Telegram", 5000 * hour)).sortedByDescending { it.time }, emptySet()).map { it.pkg })
        }
        // but before the next install
        assertEquals(900 * hour - 1, History.removed("tg", ahead.copy(firstInstall = 1), null, now, back = 900 * hour)!!.time)
    }

    @Test fun searchFindsNamePackageAndVersions() {
        val e = Event(UPDATED, "org.telegram", "Телеграм", now, version = "11.3-Beta", oldVersion = "10.9")
        for (q in listOf("", "теле", "org.tel", "beta", "10.9")) assertEquals(q, true, History.matches(e, q))
        assertEquals(false, History.matches(e, "zoom"))
    }

    @Test fun versionsAsText() {
        val e = Event(UPDATED, "tg", "Telegram", now, version = "1.12", code = 12, oldVersion = "1.11", oldCode = 11)
        assertEquals("1.11 → 1.12", History.versions(e))
        assertEquals("1.11 → 2.0", History.versions(e.copy(version = "2.0")) { it.take(4) })
        assertEquals("the same after cutting", "1. (11 → 12)", History.versions(e) { it.take(2) })
        assertEquals("and without numbers", "1.11 → 1.12", History.versions(e.copy(code = 0, oldCode = 0)) { it.take(2) })
        assertEquals("the old one is not known", "1.12", History.versions(e.copy(oldVersion = "", oldCode = 0)))
        assertEquals("1.12 (11 → 12)", History.versions(e.copy(oldVersion = "1.12")))
        assertEquals("(11 → 12)", History.versions(e.copy(version = "", oldVersion = "")))
        assertEquals("", History.versions(Event(UNINSTALLED, "tg", "tg", now)))
    }

    @Test fun theCardOfAnUninstalledApp() {
        fun e(kind: History.Kind, at: Int, version: String = "", installer: String = "") = Event(kind, "tg", "Telegram", at * hour, version = version, installer = installer)
        val past = listOf(e(UNINSTALLED, 9, "1.2", play), e(UPDATED, 8, "1.2", play), e(INSTALLED, 7), e(UNINSTALLED, 5, "1.0"), e(INSTALLED, 3, "1.0"))
        assertEquals(AppInfo("Telegram", "tg", "1.2", installer = play, firstInstall = 7 * hour, lastUpdate = 8 * hour, uninstalled = 9 * hour), History.lastKnown(past))
        // tried out again without a look: the dates belong to the time before
        // never updated: the last update is the install, as for installed apps; one that was only noticed stays unknown
        val plain = listOf(e(UNINSTALLED, 9), e(INSTALLED, 7))
        assertEquals(7 * hour to 7 * hour, History.lastKnown(plain).let { it.firstInstall to it.lastUpdate })
        assertEquals(false, History.lastKnown(plain).updated)
        assertEquals(7 * hour to 0L, History.lastKnown(listOf(e(UNINSTALLED, 9), e(UPDATED, 8).copy(noticed = true), e(INSTALLED, 7))).let { it.firstInstall to it.lastUpdate })
        val again = listOf(e(UNINSTALLED, 20)) + past
        assertEquals(AppInfo("Telegram", "tg", "1.2", installer = play, uninstalled = 20 * hour), History.lastKnown(again))
        // a time that was only noticed is not the date of the install
        assertEquals(0L, History.lastKnown(listOf(e(UNINSTALLED, 9, "1.2"), e(INSTALLED, 7).copy(noticed = true))).firstInstall)
        assertEquals("the real store", play, History.lastKnown(listOf(e(UNINSTALLED, 9, "1.2", Source.SOME_STORE), e(UPDATED, 8, "1.2", play))).installer)
        assertEquals(AppInfo("org.tried", "org.tried", uninstalled = now, noticed = true), History.lastKnown(listOf(Event(UNINSTALLED, "org.tried", "org.tried", now, noticed = true))))
        assertEquals("the uninstall is not recorded yet", 0L, History.lastKnown(past.drop(1)).uninstalled)
    }

    @Test fun uninstalledAppsTheLastOneFirst() {
        fun e(pkg: String, kind: History.Kind, at: Int, noticed: Boolean = false) = Event(kind, pkg, pkg, at * hour, noticed)
        val log = listOf(e("back", INSTALLED, 9), e("zoom", UNINSTALLED, 8, noticed = true), e("back", UNINSTALLED, 7), e("tg", UNINSTALLED, 6), e("here", UPDATED, 5),
            e("zoom", INSTALLED, 4), e("zoom", UNINSTALLED, 3), e("here", INSTALLED, 2), e("tg", INSTALLED, 1))
        assertEquals(listOf("zoom" to true, "tg" to false), History.gone(log, emptySet()).map { it.pkg to it.noticed })
        assertEquals(listOf(8 * hour, 6 * hour), History.gone(log, emptySet()).map { it.uninstalled })
        assertEquals(listOf("tg"), History.gone(log, setOf("zoom", "here", "other")).map { it.pkg })
        assertEquals(emptyList<AppInfo>(), History.gone(emptyList(), setOf("tg")))
    }

    // ---------- history.json ----------

    private val old = """{"tg":{"l":"Telegram","s":"PLAY","i":360000000,"r":0},"zoom":{"l":"Zoom","s":"FDROID","i":36000000,"r":1080000000},
        "acc":{"l":"Acc","s":"OTHER","i":7200000,"r":0},"apk":{"l":"Own","s":"APK","i":0,"r":720000000},"x":{"l":"","s":"NEVER_HEARD","i":3600000,"r":0}}"""

    @Test fun oldEntriesAreTakenOver() {
        val o = History.parseOld(old)
        assertEquals(listOf("x INSTALLED > @1", "acc INSTALLED > @2", "zoom INSTALLED > @10", "tg INSTALLED > @100", "apk UNINSTALLED > @200?", "zoom UNINSTALLED > @300?"),
            o.events.map { it.pkg + " " + short(it) })
        assertEquals(setOf("tg", "x", "acc"), o.known.keys)
        assertEquals(listOf(Source.UNKNOWN, Source.OTHER, Source.FDROID, Source.PLAY, Source.APK, Source.FDROID), o.events.map { it.source })
        assertEquals("x", o.events.first().label)
    }

    @Test fun theFirstLookAfterTheOldEntries() {
        val o = History.parseOld(old).let { it.copy(known = it.known - "acc") }
        val x = app(installed = hour, pkg = "x")
        // the last update is known, but not from which version; what has gone since is found
        assertEquals(listOf("tg UPDATED >1.1 @500", "x UNINSTALLED > @1000?"),
            look(o.known, app("1.1", 11, updated = 500 * hour)).map { it.pkg + " " + short(it) })
        assertEquals(emptyList<Event>(), look(o.known, app(), x))
        // an app that had come back with its old date has a later one in the old entries
        val returned = known(AppInfo("Telegram", "tg", firstInstall = 600 * hour))
        assertEquals(emptyList<Event>(), look(returned, app(updated = 500 * hour)))
        assertEquals("its return is not an update", emptyList<Event>(), look(returned, app(updated = 650 * hour)))
    }

    @Test fun aDamagedFileIsNoHistory() {
        for (text in listOf("", "{", """{"tg":5}""")) assertThrows(text, JSONException::class.java) { History.parseOld(text) }
        assertEquals(History.Old(emptyList(), emptyMap()), History.parseOld("{}"))
    }

    // ---------- lists ----------

    private fun list(at: Int, vararg apps: AppInfo) = Snapshot(at * hour, "", apps.toList())
    private val zoom = app(pkg = "zoom", label = "Zoom")

    @Test fun listsTellWhatHappenedBetweenThem() {
        val found = History.fromVersions(listOf(   // in any order
            list(400, app("1.2", 12, updated = 350 * hour)),
            list(200, app(), zoom),
            list(300, app("1.1", 11, updated = 250 * hour), zoom)))
        assertEquals(listOf("tg INSTALLED >1.0 @100", "zoom INSTALLED >1.0 @100", "tg UPDATED 1.0>1.1 @250", "tg UPDATED 1.1>1.2 @350", "zoom UNINSTALLED >1.0 @400?"),
            found.map { it.pkg + " " + short(it) })
    }

    @Test fun anAppLeftOutOfSomeListsWasNotUninstalled() {
        assertEquals(listOf("INSTALLED >1.0 @100"), History.fromVersions(listOf(list(200, zoom), list(300), list(400), list(500, zoom))).short())
        // installed again it has a new date
        assertEquals(listOf("INSTALLED >1.0 @100", "UNINSTALLED >1.0 @300?", "INSTALLED >1.0 @450"),
            History.fromVersions(listOf(list(200, zoom), list(300), list(400), list(500, zoom.copy(firstInstall = 450 * hour, lastUpdate = 450 * hour)))).short())
    }

    private fun e(kind: History.Kind, at: Int, version: String = "", old: String = "", noticed: Boolean = false, id: Long = 0) =
        Event(kind, "tg", "Telegram", at * hour, noticed, version, oldVersion = old, id = id)

    /** [date] is the install date of the app on the phone: 0 — not known, null — it is not there. */
    private fun merge(mine: List<Event>, vararg found: Event, date: Long? = 0) = History.merge(mine, found.toList(), now) { date }

    /** The log after a merge, the oldest first. */
    private fun merged(mine: List<Event>, lists: List<Snapshot>, date: Long?): List<Event> {
        val new = History.merge(mine, History.fromVersions(lists), now) { date }
        val changed = new.filter { it.id > 0 }.associateBy { it.id }
        val next = (mine.maxOfOrNull { it.id } ?: 0) + 1
        return (mine.map { changed[it.id] ?: it } + new.filter { it.id == 0L }.mapIndexed { i, e -> e.copy(id = next + i) }).sortedWith(compareBy({ it.time }, { it.id }))
    }

    @Test fun listsCompleteWhatIsThere() {
        val mine = listOf(e(INSTALLED, 100, id = 1), e(UPDATED, 300, "1.2", id = 2))
        val found = arrayOf(e(INSTALLED, 100, "1.0"), e(UPDATED, 200, "1.1", "1.0"), e(UPDATED, 300, "1.2", "1.1"))
        val new = merge(mine, *found)
        assertEquals(listOf(e(INSTALLED, 100, "1.0", id = 1), e(UPDATED, 300, "1.2", "1.1", id = 2), e(UPDATED, 200, "1.1", "1.0")), new)
        // and nothing the second time
        assertEquals(emptyList<Event>(), merge(new.map { if (it.id == 0L) it.copy(id = 3) else it }, *found))
        // what a look has seen stays, also an update over several versions
        assertEquals(emptyList<Event>(), merge(listOf(e(UPDATED, 300, "1.2", "1.0", id = 2)), found.last()))
        // the store, if it was not known
        val from = e(INSTALLED, 100, "1.0").copy(installer = play)
        for (unknown in listOf("", Source.SOME_STORE)) assertEquals(listOf(from.copy(id = 1)), merge(listOf(e(INSTALLED, 100, "1.0", id = 1).copy(installer = unknown)), from))
        assertEquals(emptyList<Event>(), merge(listOf(from.copy(id = 1, installer = "org.other")), from))
    }

    @Test fun anUpdateIsFoundByItsVersion() {
        val mine = listOf(e(UPDATED, 300, "1.2", "1.1", id = 2))
        assertEquals("without a date", emptyList<Event>(), merge(mine, e(UPDATED, 500, "1.2", "1.1", noticed = true)))
        assertEquals("a day apart", emptyList<Event>(), merge(mine, e(UPDATED, 310, "1.2", "1.1")))
        assertEquals("the same version much later", 1, merge(mine, e(UPDATED, 500, "1.2", "1.1")).size)
        assertEquals("another version", 1, merge(mine, e(UPDATED, 310, "1.3", "1.2")).size)
        assertEquals("another install", 1, merge(listOf(e(INSTALLED, 100, id = 1)), e(INSTALLED, 101)).size)
    }

    @Test fun anUninstallKeepsItsTime() {
        val installed = e(INSTALLED, 100, "1.0", id = 1)
        for (noticed in listOf(false, true)) for (at in listOf(300, 500))   // the app may have been left out of the list before
            assertEquals(emptyList<Event>(), merge(listOf(installed, e(UNINSTALLED, 400, "1.0", noticed = noticed, id = 2)), e(UNINSTALLED, at, "1.0", noticed = true)))
        // installed again in between: two of them
        assertEquals(listOf(e(UNINSTALLED, 300, "1.0", noticed = true)),
            merge(listOf(installed, e(INSTALLED, 400, "1.1", id = 2), e(UNINSTALLED, 500, "1.1", id = 3)), e(UNINSTALLED, 300, "1.0", noticed = true)))
    }

    @Test fun aReinstallBetweenTwoListsDoesNotReplaceTheLastUninstall() {
        val lists = listOf(list(150, app()), list(250, app("2.0", 20, installed = 200 * hour)), list(350))
        val all = listOf("INSTALLED >1.0 @100", "UNINSTALLED >1.0 @200?", "INSTALLED >2.0 @200", "UNINSTALLED >2.0 @300?")
        // as from history.json, which has the last install or the first one
        val last = merged(listOf(e(INSTALLED, 200, id = 1), e(UNINSTALLED, 300, noticed = true, id = 2)), lists, null)
        assertEquals(all, last.short())
        val first = merged(listOf(e(INSTALLED, 100, id = 1), e(UNINSTALLED, 300, noticed = true, id = 2)), lists, null)
        assertEquals(all, first.short())
        assertEquals("without entries", all.dropLast(1) + "UNINSTALLED >2.0 @350?", merged(emptyList(), lists, null).short())
        for (log in listOf(last, first)) assertEquals(log, merged(log, lists, null))
    }

    @Test fun installsThatOnlyTheListsKnowSeparateUninstallsToo() {
        val lists = listOf(list(150, app()), list(200), list(350, app("2.0", 20, installed = 300 * hour)))
        for (noticed in listOf(false, true)) {
            val once = merged(listOf(e(UNINSTALLED, 500, "2.0", noticed = noticed, id = 1)), lists, null)
            assertEquals(listOf("INSTALLED >1.0 @100", "UNINSTALLED >1.0 @200?", "INSTALLED >2.0 @300", "UNINSTALLED >2.0 @500" + if (noticed) "?" else ""), once.short())
            assertEquals("loaded again", once, merged(once, lists, null))
        }
    }

    @Test fun aReinstallThatWasUpdatedKeepsItsUninstall() {
        val lists = listOf(list(150, app()), list(250, app("2.0", 20, installed = 200 * hour)))
        val mine = listOf(e(INSTALLED, 200, id = 1), e(UPDATED, 400, "2.1", id = 2))
        assertEquals(listOf("INSTALLED >1.0 @100", "UNINSTALLED >1.0 @200?", "INSTALLED >2.0 @200", "UPDATED >2.1 @400"), merged(mine, lists, 200 * hour).short())
    }

    @Test fun anAppThatIsStillThereWasOnlyLeftOut() {
        val gone = e(UNINSTALLED, 300, "1.0", noticed = true)
        assertEquals(emptyList<Event>(), merge(emptyList(), gone, date = 100 * hour))
        assertEquals("installed again since", listOf(gone, Event(INSTALLED, "tg", "Telegram", 400 * hour)), merge(emptyList(), gone, date = 400 * hour))
        assertEquals("which is there already", listOf(gone), merge(listOf(e(INSTALLED, 400, "1.0", id = 1)), gone, date = 400 * hour))
        // updated later, so it was there
        assertEquals(emptyList<Event>(), merge(listOf(e(UPDATED, 400, "1.1", id = 1), e(UNINSTALLED, 900, "1.1", id = 2)), gone, date = null))
    }

    @Test fun anAppOfTheNewestListThatIsNotThereWasUninstalled() {
        val lists = listOf(list(200, app()), list(400, app("1.1", 11, updated = 300 * hour)))
        val once = merged(emptyList(), lists, null)
        assertEquals(listOf("INSTALLED >1.0 @100", "UPDATED 1.0>1.1 @300", "UNINSTALLED >1.1 @1000?"), once.short())
        assertEquals(once, merged(once, lists, null))
        assertEquals("a newer list knows it too", once, merged(once, lists + list(500), null))
        assertEquals("it is there", 2, merged(emptyList(), lists, 100 * hour).size)
    }

    @Test fun afterDeletingTheListsBringEverythingBack() {
        val found = History.fromVersions(listOf(list(200, app(), zoom), list(300, app())))
        assertEquals(found.toSet(), History.merge(emptyList(), found, now) { if (it == "tg") 100 * hour else null }.toSet())
    }

    /** Made-up lives of an app, with looks, reported uninstalls and lists that may leave it out: what must hold after every merge. */
    @Test fun whateverHappenedAMergeKeepsTheLogInOrder() {
        for (seed in 1..20_000) {
            val r = Random(seed)
            var app: AppInfo? = null
            var known = emptyMap<String, AppInfo>()
            var looked = 0L
            var log = emptyList<Event>()
            var archived = false
            var kept = emptySet<String>(); var forgotten = emptySet<String>()   // as the store keeps them
            var hidden = false   // forgotten by the user, and not installed since
            val lists = ArrayList<Snapshot>()
            fun write(e: Event) { log = log.filter { it.id != e.id || e.id == 0L } + if (e.id > 0) e else e.copy(id = (log.maxOfOrNull { it.id } ?: 0) + 1) }
            fun look(now: Long) {
                val gone = log.filter { it.kind == UNINSTALLED }.maxOfOrNull { it.time }?.let { mapOf("tg" to it) }.orEmpty()
                val here = listOfNotNull(app).mapTo(HashSet()) { it.pkg }
                val before = known.keys
                for (e in History.look(known, listOfNotNull(app), gone, now, looked)) write(e)
                forgotten = forgotten - History.back(forgotten, here) { true }.toSet()
                kept = History.kept(kept, before - here, History.gone(log.sortedByDescending { it.time }, emptySet()).map { it.copy(archived = archived) } +
                    forgotten.map { AppInfo(it, it, archived = archived) }, here) { archived }
                known = listOfNotNull(app).associateBy { it.pkg }; looked = now
            }
            var at = 0L
            var version = 1
            repeat(r.nextInt(3, 25)) {
                at += r.nextLong(1, 30) * hour
                val a = app
                fun reported() {
                    val e = History.removed("tg", known["tg"], log.maxByOrNull { it.time }, at, kept = "tg" in kept)
                    if (e != null) { write(e); if (e.id == 0L) forgotten = emptySet() }
                    kept = emptySet(); known = emptyMap()
                }
                when (r.nextInt(8)) {
                    0 -> if (a == null) { app = app("$version", version.toLong(), installed = at); archived = false; hidden = false } else {
                        app = null
                        if (r.nextInt(3) > 0) reported()
                    }
                    // Android reports only the final removal
                    6 -> if (a != null) { app = null; archived = true } else if (archived) { archived = false; reported() }
                    7 -> if (a == null && log.maxByOrNull { it.time }?.kind == UNINSTALLED) { look(at); forgotten = setOf("tg"); hidden = true; if (r.nextBoolean()) log = emptyList() }
                    1 -> if (a != null) { version++; app = a.copy(versionName = "$version", versionCode = version.toLong(), lastUpdate = at) }
                    2, 3 -> {
                        look(at)
                        if (r.nextInt(8) == 0) log = emptyList()   // deleted by the user
                    }
                    else -> lists += Snapshot(at, "", if (r.nextInt(6) == 0) emptyList() else listOfNotNull(a))
                }
            }
            look(at + hour)   // when AppShelf opens, before the user can load the lists
            fun load(mine: List<Event>, now: Long): List<Event> {
                val new = History.merge(mine, History.fromVersions(lists), now) { app?.firstInstall }
                val changed = new.filter { it.id > 0 }.associateBy { it.id }
                val next = (mine.maxOfOrNull { it.id } ?: 0) + 1
                return mine.map { changed[it.id] ?: it } + new.filter { it.id == 0L }.mapIndexed { i, e -> e.copy(id = next + i) }
            }
            val once = load(log, at + 2 * hour)
            assertEquals("$seed: loaded again", once, load(once, at + 3 * hour))
            for (e in log) assertEquals("$seed: moved", e.time to e.noticed, once.first { it.id == e.id }.let { it.time to it.noticed })
            val newest = once.maxWithOrNull(compareBy({ it.time }, { it.id }))
            if (newest != null && (app != null || once.size > log.size)) assertEquals("$seed: ${once.short()}", app == null, newest.kind == UNINSTALLED)
            // the app list tells the same as the log: when it was uninstalled, or that it is there
            val sorted = once.sortedWith(compareByDescending<Event> { it.time }.thenByDescending { it.id })
            val gone = History.gone(sorted, emptySet())
            if (hidden) assertEquals("$seed: forgotten", emptyList<AppInfo>(), History.gone(sorted, forgotten))
            assertEquals("$seed: the app list", listOfNotNull(newest?.takeIf { it.kind == UNINSTALLED }?.let { it.time to it.noticed }), gone.map { it.uninstalled to it.noticed })
        }
    }

    @Test fun twoPhones() {
        assertEquals(listOf(zoom) to emptyList<AppInfo>(), History.compare(listOf(app(), zoom), listOf(app())))
    }
}
