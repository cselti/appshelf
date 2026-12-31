# AGENTS.md — AppShelf

Repository instructions for AI coding agents working on **AppShelf** (`io.github.cselti.appshelf`), a fork of `Xtratter/appshelf`.

## Safety & GitHub Rules (Hard Rules)

These rules always apply. The `PreToolUse` command-guard hook (`.agents/hooks/command-guard.py`) catches most shell commands that break them (it asks for recursive deletes and blocks the rest), and `.claude/settings.json` denies the GitKraken push and PR tools in Claude Code. Both are safety nets: never work around them, and follow the rules where they cannot see (scripts, aliases, other tools).

- **Recursive deletes need the user's approval** (`rm -r`, `rm -rf` and every other spelling), except in the agent's own scratchpad folder, given by its full path and in a command of its own. The guard makes the agent ask; state exactly what will be deleted, and do not retry or work around a refusal.
- **Never run `git push`** — keep commits local for the user to review and push.
- **Never create pull requests** (`gh pr create` or REST/GraphQL PR creation endpoints) — prepare the branch and commits and let the user open PRs.
- **Always use `gh` CLI for GitHub operations** (issues, PR inspection, repos, releases, Actions). Never use `curl`, `wget`, or `http` to call or scrape `github.com` / `api.github.com`.
- After changing the guard, run `python3 .agents/hooks/test_command_guard.py`.

## Official Tooling & Documentation Lookup

- **Official `android-cli` skill**: Use the `android` CLI for:
  - Authoritative Android Framework docs: `android docs search "<query>"` and `android docs fetch <kb-url>`
  - Device/emulator deployment and inspection: `android run`, `android install`, `android layout`, `android screen capture`, `android input`, `android emulator`
  - Built artifact inspection (size, permissions, R8 output): `android analyze app/build/outputs/apk/release/*.apk`
  - SDK management (`android sdk`) and Android Studio symbol lookup (`android studio`)
  - Do **not** use `android preview` — AppShelf uses pure Android `Views`, not Jetpack Compose.
  - Do **not** copy or vendor the official `android-cli` skill into this repository.
- **Context7 MCP**: Use Context7 MCP (`resolve-library-id` + `query-docs`) for version-specific **Kotlin 2.0**, **Gradle 8.10**, **AGP 8.7**, and **JUnit 4** documentation. Keep `android docs` primary for Android Framework APIs, and never use Context7 as a reason to add runtime dependencies.
  - In Antigravity: configured via the Context7 Marketplace plugin.
  - In Claude Code: configured via `.mcp.json`.

## Project Snapshot & Hard Constraints

- **App**: AppShelf, `applicationId` `io.github.cselti.appshelf`: use it with `adb` and `run-as`. The code keeps the package (`namespace`) `io.github.xtratter.appshelf` of the original app, so that its changes can be merged; do not rename it. An activity is started as `io.github.cselti.appshelf/io.github.xtratter.appshelf.MainActivity`. GPL-3.0-or-later, pure Android `Views` (no XML layouts beyond `app/src/main/res/layout/activity_main.xml`).
- **Toolchain**: Kotlin `2.0.21`, AGP `8.7.3`, Gradle `8.10.2`, `minSdk 26`, `compileSdk`/`targetSdk 35`, Java/Kotlin bytecode target `17`.
- **Zero third-party runtime dependencies**: `app/build.gradle.kts` has only `testImplementation("junit:junit:4.13.2")` and `testImplementation("org.json:json:20240303")`. Do **not** add AndroidX, Material Components, Compose, Coroutines, OkHttp, Gson, Retrofit, Room, or WorkManager unless explicitly requested.
- **No reflection**: `app/proguard-rules.pro` uses default R8 optimization with no keep rules (the only reflective call is the guarded `SystemProperties` lookup in `Apps.kt`). Keep new code R8-safe without adding keep rules.
- **Privacy & opt-in network**: Do not make unsolicited network requests. Google Play is asked only from `PlayDialog`, after the user's tap. The table of F-Droid's categories is downloaded only from `FdroidDialog`, after the user's tap. Respect `Prefs.catalogChosen` and `Prefs.catalogUrl`. Keep credentials encrypted with `Secret.kt` (Android Keystore) on device and `Passphrase.kt` (PBKDF2-HMAC-SHA256 + AES-GCM) in exported settings.

## Build & Verification Commands

```sh
./gradlew testDebugUnitTest    # Pure-JVM unit tests (required for logic changes)
./gradlew assembleDebug        # Debug APK for the emulator: app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # R8-minified release APK (matches .github/workflows/build.yml)
```

Requires JDK 17 and Android SDK `platforms;android-35` + `build-tools;35.0.0`. CI builds run on pushes to `main`, `v*` tags, PRs, and manual dispatch.

### Testing on an emulator

Unit tests do not cover windows, storage or Android APIs: **check every change that a user can see on an emulator** before calling it done, and say what was not checked.

```sh
android emulator list                                             # available AVDs
android emulator start --headless <avd>                           # returns when it is ready
android run --device=<serial> --apks=app/build/outputs/apk/debug/app-debug.apk
android layout --device=<serial> --flat                           # texts and positions; prefer it to screenshots for checks
android screen capture --device=<serial> --output=screen.png      # look at the result, not only at the texts
adb -s <serial> logcat -d -b crash                                # must be empty at the end
android emulator stop <serial>
```

- **Leave the user's emulator or phone alone**: a device that is already running (see `adb devices`) has the user's own data. Do not install, clear or change anything there unless the user asks; use another AVD, always pass the serial, and stop only what you started.
- The same AVD cannot run twice, unless every instance was started with `emulator -read-only`. If the only AVD is in use, make a separate one.
- Go through the user's steps from start to end, including Cancel, going back, and what is really stored (`adb shell run-as io.github.cselti.appshelf cat files/tags.json`, `files/reviews.json`, `shared_prefs/prefs.xml`) or written to the saved file.
- For new or changed screens also check: Russian, light and dark theme, rotation, a narrow screen (`adb shell wm size` / `wm density`) and a large font (`settings put system font_scale 2.0`).

### Updating the documentation

A change is done only when the texts about it are right. **In the same change, without being asked**, update those that it makes wrong or incomplete:

- `README.md` and `README.ru.md`: features, permissions, the file list, build commands. Both languages say the same.
- `AGENTS.md` (`CLAUDE.md` only includes it): the file map, the list and number of tests, rules and invariants that a later change must not break. `uikit/AGENTS.md` only when the vendored kit is updated.
- `fastlane/metadata/android/{en-US,ru-RU}/full_description.txt`: only what a user of the app cares about, in one short line per feature, at most 4000 characters per file; `short_description.txt` only if the purpose of the app changes.
- The help texts in the app (`h_*` strings), in both languages.

Describe what the app does now, not how it changed. `CHANGELOG.md`, `CHANGELOG.ru.md` and the Fastlane `changelogs/` wait for the release (skill `release-version`). A change that nobody can notice in these texts, such as an internal fix, needs no update.

## Architecture & File Map

- **Domain & scanning** (`app/src/main/java/io/github/xtratter/appshelf/`):
  - `Model.kt` (`AppInfo`, `Source`, `UpdateItem`; `Entry`: what the user has set for an app, with its date, and the one merge rule for links, tags, notes, ratings and favorites), `Apps.kt` (parallel `PackageManager` load + unchanged-app cache: raise `Apps.RULES` when what is read for an app changes, or unchanged apps keep the old values; what is reused comes only from the cache file that the stamp describes, never from a list in memory), `AppListModel.kt` (sort/search/memo cache; `order` is the one shown, `orders` those that the list has values for)
  - `AppSort.kt` (pure logic, after Zero Apps: keep the note of origin): the orders of the list on the screen (`AppOrder`: name, install date, last update, APK size) and its headings. The order changes **only the view**: whatever is saved, shared, updated or installed in a row is sorted with `ListFile.sorted`, or two saved lists with the same apps could differ just in their order. An order that an opened list has no values for is not offered, and the list is by name then, without changing `Prefs.appOrder`. `Prefs.appOrderReversed` is one switch for all orders, also for that one; apps without a value stay last and equal ones by name in a reversed order too. The order is not a filter: `MainActivity.filtered` and `clearFilters` do not know it. The value that the list is sorted by (by name: the install date) is on the first line of a row, and the version on the second. Only if an update or, in an opened list, the state of the app is on the first line, the value takes the place of the version on the second one, except by name. In compact rows it takes the place of the version, never of an update or that state; by name they show the version. A detailed row has none of this: all values that the list has are in its strip, the one it is sorted by in the accent colour (`AppItemView.kt`)
  - `Suggest.kt` (`Category`: our own list of kinds of apps, for suggesting tags. Its ids may be stored in files, so they never change. Whatever knows categories is mapped to this list; now that is only Android's `ApplicationInfo.category`). `AppInfo.category` is read again on every load, also for apps from the cache (`Apps.withCategory`), because a store can change it without an update of the app. Neither it nor `AppInfo.size` (all APK files of the app, without its data) is ever written to saved lists: `AppInfo.asSaved` takes both off an app that is added to an opened list, or the list would differ from its file
  - `Prefs.kt`, `Secret.kt` (Keystore AES-GCM), `Passphrase.kt` (PBKDF2 + AES-GCM)
- **Serialization & export**:
  - `ListFile.kt` (JSON/CSV/Markdown, sorting, sections), `FileActions.kt`, `SettingsIO.kt`
  - `ListEdit.kt` (editing an opened saved list, `ListOrigin`: where it came from)
- **Tags**:
  - `Tags.kt` (`Tag`, `TagEntry`, `TagBook`: pure logic, merge by date), `TagStore.kt` (`files/tags.json`, separate from `links.json`), `TagDialogs.kt`, `SuggestDialog.kt` (the window «Suggested tags», opened from the Tags window; it also has the names of the categories); the filter rows (the order of the list; sources, with «Left out» after «All»; tags, with «Without tags» at the end; favorites, note and ratings) are in `Chips.kt`, and `MainActivity.filtered` must know every filter. Colors never go into saved lists; names, colors and assignments are in the exported settings (`SettingsIO.kt`)
  - `Suggest.kt` (pure logic) suggests tags from the categories of apps, only for apps without tags, and changes nothing before `Suggest.apply`. Tags added for many apps at once have no date (`Tags.guess`): in a merge the tags that the user has given an app by hand win, whichever phone they come from. A tag can have a `category`: apps of that kind are suggested for it. The category stays when the tag is renamed (`Tags.put`), at most one tag has it (`Tags.own`), and like the colour it is in `tags.json` and the exported settings, never in saved lists (the export of links for the catalog has it, and tells the user). A tag without one is written as before, so other people's files do not change. What kind an app is comes into `Suggest` as a function, so another source of categories changes no rule. Nothing is ever tagged without the user: `SuggestDialog` assigns on «Add», and `TagDialogs.pick` shows the suggested tag first for one installed app, never ticked in advance, and creates a missing tag only on «Done»
  - The table of F-Droid's categories: `tools/fdroid_categories.py` makes `data/categories.txt` from F-Droid's index (81 MB, never committed) and stops on a category of F-Droid that it does not know (F-Droid lists the categories of an app by the alphabet, so `pick` must not go by their order); `FdroidTable.kt` (pure logic) reads it, `FdroidCategories.kt` downloads it from the main branch of the repository (`URL_TABLE`) and keeps it in `files/fdroid-categories.txt`, `FdroidDialog.kt` is the window. The table is **not in the APK** (the user's decision: it would be a stale snapshot) and is downloaded only on the user's tap. Its data is AGPL-3.0 (fdroiddata): keep the notes in the file and in both READMEs. Renew the file from time to time and before a release (skill `release-version`)
  - Google Play as a second source of categories: `PlayCategory.kt` (pure logic: Play's ids → `Category`, reading the replies, the answers file, `kind`: Play's answer before Android's category), `PlayCategories.kt` (`files/play-categories.json` with Play's own ids, and the run in the background), `PlayDialog.kt` (what is sent, account picker, progress), `PlayApi.kt`, `PlayAccount.kt`, `PlayDevice.kt`, `Proto.kt` (taken from Zero Apps, GPL-3.0-or-later: keep the note of origin). Invariants: nothing is sent before the user has seen `pl_text` and tapped «Ask»; only apps with `Source.PLAY`, without tags and without an answer are asked about; the token is never stored or logged; the account and the registration of the phone are in the preferences file `play`, which is left out of the exported settings and of Android's backup (`backup_rules.xml`, `data_extraction_rules.xml`), and so are the answers: the app says that they stay on the phone; log lines about replies have numbers and names of categories only, and what a reply looks like only for Google Maps. The run itself is `PlayRun.kt` (pure logic): «nothing» is stored for good, so only after the run has seen that it can read categories, if need be by asking about Google Maps, whose category is known (`pl_text` says so); an app that Play cannot answer about is skipped and left for another time; what was answered is saved on every way out; `PlayApi.send` checks for a stop before every request. The run does not belong to a screen: `PlayDialog.attach`/`detach`, like `ApkBackupDialog`, and at its end only who is still waiting in front of the progress window is taken on to the suggestions. «Sign out» must be reachable as long as an account is stored (`PlayDialog.line`). What runs on a phone showed, so that it is not tried again: the reply for several apps (`bulkDetails`) has no category, so each app is asked about on its own; the client of 2020 that Zero Apps names gets no category at all, so the requests carry the version of the Play Store on the phone (`PlayDevice.kt`); the place of the category is `PlayCategory.PLACES`, and `placeOf` finds it again in the reply about Google Maps if Google moves it. Requests go one at a time with a pause; on HTTP 429 or 503 the run waits as `PlayCategory.wait` says (the server's `Retry-After` or longer each time, three times at most), goes on more slowly, and a stop during the wait ends the run without an error. The order of the sources is in `SuggestDialog.kind`: the link catalog (a person set it), then the table of F-Droid, then Google Play's answer, then Android. The export of the user's links for the catalog (`LinkStore.catalogExport`) adds the category of an app by its tags, but only for apps that are in the file for their links. A new `Category` goes to the end of the enum and needs a name in both languages (`SuggestDialog.title` does not compile without it)
- **Notes, ratings & favorites**:
  - `Reviews.kt` (`NoteEntry`, `RateEntry`, `FavoriteEntry`, `ReviewBook`: pure logic, fields in files), `ReviewStore.kt` (`files/reviews.json`, separate from `links.json`), `NoteDialog.kt`, `Stars.kt`, `Heart.kt`. A note, a rating and the favorite mark do not depend on each other, and each has its own date
  - A favorite is only a mark to filter by: it must not change what is saved, backed up or updated. In the app it is written «Favourite», in code and files `favorite`
  - On the WebDAV server they stay in `links.json` with the links: older versions read and write notes there, with one date (`updated`) for links and note; a rating or a favorite must not make it newer, or it would replace a newer note there. Older versions drop fields that they do not know, and the next sync of a newer one adds them again. A second file would make them lose notes. `Links.writeMine` says what must stay in it
  - Files have `rate` as a whole number from 1 to 5 (Markdown: `4 ⭐`) and `favorite` as `true` (Markdown: `❤️` before the name); without ratings and favorites, lists are the same as before. A saved list does not say what was removed: there is only its absence, which changes nothing on the phone
  - Entries from a CSV have no date (0). Of two such, the one from the list opened later wins, also against the server (`Opened`); editing a list keeps them (`ListEdit.apply`)
- **What goes into the saved list**:
  - `SaveChoice.kt`: ticked apps (`Prefs.saveSkipped`) or ticked tags (`Prefs.saveTags`), the one confirmed last is used (`Prefs.saveByTags`), and neither changes the ticks of the other. The rule itself is `ListFile.chosen`
  - The "left out" marks (`Prefs.excluded`) are separate: no choice changes them, and a marked app is neither offered nor saved, whichever way is used. Only an explicit selection in the main list can still save it. The «Left out» chip filters by the marks, a long press on it changes them
  - An empty list is never saved (`Sync.kt`, `LocalBackup.kt`, `SaveChoice.orTell`), and a list made by tags says so in the file (`Snapshot.limited`), so that it is not taken for the whole phone
- **WebDAV, local backup & scheduling**:
  - `WebDav.kt`, `Sync.kt`, `LocalBackup.kt` (offline SAF folder/file backup, version rotation, `AlarmManager` + `JobScheduler` with `NETWORK_TYPE_NONE`), `Schedule.kt`, `ServerLists.kt`, `SchedulePicker.kt`
- **Links & GitHub updates**:
  - `Links.kt`, `LinkStore.kt` (also the sync of links, notes, ratings and favorites; the catalog may give an app a `"category"` beside its `"links"`, with an id of `Category`: it comes with the same download as the links, so there is no request of its own and none while the catalog is off. An app without a category is written as an array, as always, so that versions before the categories read the file), `Updates.kt`, `UpdateNotifier.kt`, `UpdateAll.kt`
- **APK backups, install/restore & history**:
  - `ApkBackup.kt`, `ApkInstaller.kt`, `Uninstaller.kt`, `InstallReceiver.kt`, `InstallUi.kt`
  - `RestorePlan.kt`, `Store.kt`, `PhoneCompare.kt`
  - The history: `History.kt` (pure logic: what counts as an event and when it happened, also comparing two lists), `HistoryStore.kt` (the SQLite database `history.db`, after the event log of Zero Apps: keep the note of origin; `RemovalReceiver`). Of installs, updates and uninstalls, Android tells a closed app only about uninstalls (`PACKAGE_FULLY_REMOVED`), so installs and updates are found by a **look**: when AppShelf opens, at every uninstall, with every scheduled backup and once a day (`HistoryStore.JOB_ID` in `SyncJob`). The main screen, the WebDAV sync and the local backup pass it the list that they have loaded anyway. Invariants: a look compares with the table `apps`, not with the entries, so deleted entries do not come back; times come from Android, and one that is not known is marked (`Event.noticed`) and never shown as exact; `History.find` decides what is written, and under the lock every app that differs is compared with Android again, because the list may be older than what a broadcast has written; an uninstall known only from the next install is dated 1 ms before it, so that the order never depends on the ids; an app that was missing at the last look (table `looked`) and has an older install date has come back; apps on a memory card that is not there are not uninstalled (`isAway`); a list without AppShelf itself is not complete and is ignored; system apps are left out (the user's decision). The names of `History.Kind` are stored: never change them. The history is left out of Android's backup and of the exported settings: on another phone every app that is not there yet would count as uninstalled. `history.json` of older versions is taken over in the transaction that creates the database, and stays in the backup rules, which also apply when an old backup is restored
  - `HistoryDialog.kt`, the window «History»: full height, the chips are the header of the list and scroll away with it. It reads the entries in the background, follows changes (`HistoryStore.watch`) and is there again after a recreation of the screen (`save`, `restore`, `detach`). A tap opens the app card; for an uninstalled app it gets what the history knows (`History.lastKnown`, `Row.uninstalled`). The window of one app (`State.pkg`) is opened from «History ›» beside the dates of the card, where it needs no line of its own; without room there it is a line (`CardAction.HISTORY`)
  - Older lists of this phone on the server (`HistoryDialog.load`, only on the user's tap) go through the same rules: `History.fromVersions` finds the events between them, `History.merge` adds only what the log lacks, so loading them twice adds nothing, and never changes the time of an entry; its end is made to fit the phone. `HistoryTest` checks this with made-up lives of an app: extend it with every new rule. A list does not say that apps were left out of it: an app that is there later with the same install date, or is still on the phone, was not uninstalled
- **UI & dialogs**:
  - `MainActivity.kt` (~1,240 LOC — keep it from growing), `AppItemView.kt` (a list row in three heights, `RowStyle`. What only a detailed row shows is `Row.details`, made when the row comes on the screen: working out dates and links for the whole list would slow down every letter typed in the search. The columns of its strip are made for the widest values, not for those of the row, or they would not stand at the same place in all rows. Its mark for an APK backup needs the list of copies: `MainActivity.render` asks for it once per screen, only in this view), `RowLayout.kt` (pure logic: where the tags and the columns stand, also the tags of a normal row), `Icons.kt`
  - `FabMenu.kt`: the button ≡ and its menu, a part of the main screen and not a window. In ≡ is what the user does with the list, in the menu ⋮ (`MenuDialogs.kt`) are the settings; a new item goes where it belongs by this rule. The most important item of ≡, Save, is the last one, next to the button, and in a low window the menu opens scrolled to it. While it is open, touches, the keyboard, the mouse wheel and TalkBack must not reach the views behind it. The Save and Restore windows are both in `SaveDialog.kt`
  - `Ui.kt` (on the main card use its `hero…` colours: `TEXT2`, `TEXT3` and `WARN` are hard to read there), `Theme.kt`, `Kit.kt`, `UiThread.kt`, `DialogKit.kt`
  - Dialogs: `ApkBackupDialog.kt`, `CatalogDialog.kt`, `DetailsDialog.kt`, `HistoryDialog.kt`, `LinkEditDialog.kt`, `ListEditDialog.kt`, `LocalBackupDialog.kt`, `MenuDialogs.kt`, `NoteDialog.kt`, `PassphraseDialog.kt`, `RestorePlanDialog.kt`, `SaveDialog.kt`, `SelectDialog.kt`, `SettingsDialog.kt`, `SuggestDialog.kt`, `SyncDialog.kt`, `TagDialogs.kt`
  - The app card (`DetailsDialog.kt`) must fit on one screen with tags, a rating, the heart, a note and two links: put an explanation into the long-press help, not into the card. `CardActions.kt` (pure logic) decides which buttons it has, in which form and order. The heart is one of them, also for an app that is not on the phone, and the only one that does not close the card (`Heart.toggle`)
- **Vendored UI kit** (`app/src/main/java/io/github/xtratter/uikit/`):
  - 8 files copied from `Xtratter/android-ui-kit` v1.1 (`M3.kt`, `M3Dialog.kt`, `M3Drawables.kt`, `M3Widgets.kt`, `EdgeBlur.kt`, `Expressive.kt`, `Haptics.kt`, `Help.kt`). See `app/src/main/java/io/github/xtratter/uikit/AGENTS.md`.
- **Unit tests** (`app/src/test/java/io/github/xtratter/appshelf/`):
  - 22 pure-JVM JUnit 4 files: `ApkBackupTest.kt`, `AppSortTest.kt`, `CardActionsTest.kt`, `FdroidTableTest.kt`, `HistoryTest.kt`, `LinksTest.kt`, `LinksEdgeTest.kt`, `ListEditTest.kt`, `ListFileTest.kt`, `ListModelTest.kt`, `LocalBackupTest.kt`, `PassphraseTest.kt`, `PlayRunTest.kt`, `PlayTest.kt`, `RestorePlanTest.kt`, `ReviewsTest.kt`, `RowLayoutTest.kt`, `ScheduleTest.kt`, `SuggestTest.kt`, `TagsTest.kt`, `UpdateNotifierTest.kt`, `UpdatesEdgeTest.kt`.
- **Metadata & release**:
  - `docs/fdroid/io.github.xtratter.appshelf.yml` (of the original app, with its package name and repository), `fastlane/metadata/android/{en-US,ru-RU}/`, `CHANGELOG.md`, `CHANGELOG.ru.md`.

## Code Conventions & Invariants

- **English-only comments**: Write all new and edited code comments and KDoc in **English**. Existing upstream files contain Russian comments; do not bulk-translate untouched files.
- **Bilingual UI strings**: Add or update both `app/src/main/res/values/strings.xml` (English) and `app/src/main/res/values-ru/strings.xml` (Russian) for any user-visible text.
- **Pure-JVM testable logic**: Keep business logic decoupled from `android.*` (as in `ListFile.kt`, `RestorePlan.kt`, `Schedule.kt`, `Links.kt`, `History.kt`, and the non-Android sections of `LocalBackup.kt`, `Updates.kt`, `Apps.kt`). Add JUnit 4 tests in `app/src/test/java/io/github/xtratter/appshelf/` for new or changed logic.
- **Keep `MainActivity.kt` lean**: Place new dialogs and workflows in dedicated files built with `DialogKit.kt`, `Ui.glassDialog(...)`, `Haptics`, and `Help` (long-press help).
- **Threading & recreate safety**: Run I/O on `MainActivity.io` or background services/executors. Marshal UI updates through `ui { ... }` or `liveHost(...)` in `UiThread.kt` so callbacks never touch destroyed activities. Preserve new screen state across recreation in `onSaveInstanceState` (use `cacheDir` for large payloads).
- **Preferences & Android backup**: Keep appearance settings (`theme`, `translucent`, `row_style`, `app_order`, `app_order_reversed`) in the `"ui"` `SharedPreferences` file (excluded in `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml`). Add any device-local, secret, or runtime-state key in `Prefs.kt` to `Prefs.NOT_EXPORTED`. Make a preference with `bool`, `int`, `long` or `str`, or add its type to `Prefs.kinds`: a settings file with another type would otherwise crash the app at every start.
- **Fork & git hygiene**: `origin` is `cselti/appshelf` (fork of `Xtratter/appshelf`). Keep per-user `.idea/` files ignored per `.gitignore`. When preparing work intended for upstream `Xtratter/appshelf`, branch cleanly without fork-only IDE/agent files and with the original `applicationId`.

## Workspace Skills

Use the skills in `.agents/skills/` for recurring workflows. Claude Code only reads `.claude/skills/`, so each skill is symlinked there; for a new skill also run `ln -s ../../.agents/skills/<name> .claude/skills/<name>`:

- **`add-app-store-source`**: Adding or updating a recognized app store/installer `Source` (`Model.kt`, `Store.kt`, `RestorePlan.kt`, strings, tests, docs).
- **`release-version`**: Bumping versions, updating bilingual changelogs & Fastlane notes, running checks, and updating F-Droid metadata.
