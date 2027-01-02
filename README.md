# 📚 AppShelf

[![Build](https://github.com/Xtratter/appshelf/actions/workflows/build.yml/badge.svg)](https://github.com/Xtratter/appshelf/actions/workflows/build.yml)

[Русский](README.ru.md) · **English**

A list of the apps installed on your phone — **name, package, where each one came from and when it was installed**,
sorted by name. Save it to a file, and after a factory reset or on a new phone open it again: AppShelf shows
which apps are missing and opens each one in the right store.

## Screenshots

<p><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="180"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="180"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="180"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="180"></p>

## Features

- **All installed apps**, sorted by name like a dictionary (upper/lower case and Ё/Е don't matter), with letter headers — or, with the first chip above the list, by install date or last update (with a header for each month) or by APK size, each also in reverse; saved lists are always sorted by name
- **Source** of every app: Google Play, F-Droid (and Droid-ify, Neo Store, Aurora Droid, F-Droid Classic, Foxy Droid), Aurora Store, Obtainium, Komi Store, RuStore,
  GetApps, Galaxy Store, AppGallery, Amazon, Accrescent, Epic Games Store, Aptoide, APKPure, APKMirror Installer — or an **APK file**, including the app it was opened from ("APK · via Telegram"); files installed with InstallerX, SAI or App Manager count as APK files too. Komi Store passes its files to Android's own installer, and Android normally does not tell other apps where such a file came from: these apps stay under "APK file", unless Komi Store installs through Shizuku, Dhizuku or root with `zed.rainxch.githubstore` set as the installer
- **Install date**, version, last update and APK size in the app card
- **Search** by name, package or your notes (tap anywhere on the top bar), **filter chips** by source, tag, favourites, rating and note and for the apps you left out, optional system apps
- **Tags**: group apps your way — a tag has a name and a colour, an app can have any number of them; tap one or more tags in the row under the source chips
  to show only their apps, or "Without tags" to find the apps that have none yet; long-press a tag to rename it, change its colour, choose or save its apps, or delete it. Tag names are saved with the list (JSON, CSV, Markdown) and come back when you open a JSON or CSV one; "Apps with tags" under "Change" on the Save page makes the saved list of the apps with the tags you tick. Tags, with their colours and apps, are also part of the app settings backup. To start quickly, "Suggest tags" in the Tags window (menu ⋮) offers tags for the apps that have none yet, by the kind of app Android knows — games, music, maps and so on: you see the tags, choose their apps, and nothing is tagged before you tap "Add". The tag window of a single app shows the tag that fits its kind first, not ticked. It works offline; Android knows the kind only where the developer or the store has set it. For the apps installed from Google Play you can also ask Google Play, which knows finer kinds (tools, finance, shopping…): "Ask Google Play" in the same window first shows what is sent — it uses a Google account of the phone that you choose, registers the phone with Google Play once and sends the package names of those apps (and sometimes that of Google Maps, to check that the answers can be read) — and nothing is sent before you tap "Ask". The answers stay on the phone. For apps that F-Droid has, "Get the categories of F-Droid apps" downloads a table made from F-Droid's index (one file of about 130 KB from this repository, the same for everybody, only when you tap it); it also covers apps that did not come from Google Play. When several of these know an app, the link catalog comes first (a person has set it there), then the F-Droid table, then Google Play, then Android
- **Save the list**: "Save to a file" on the Save page writes JSON, the backup to restore from, in one tap; "Share or export" shares it as text or saves Markdown (to read, e.g. in Obsidian) or CSV (for spreadsheets)
- **Choose what goes into the list**: "Change" on the Save page offers "Apps in the list" (checkboxes, search and select all / none) or "Apps with tags"; each remembers its ticks, the one you confirm last is used, and a mark shows which. "Left out of the list" is there too. Without tags and with nothing left out, the checklist of apps opens at once.
  Separately from that, you can mark an app as left out (from its card or the selection bar): it is not offered there and not saved, shared or backed up, whatever its tags, unless you select it in the list yourself. The "Left out" chip shows only these apps; long-press it to change which they are.
  If not all apps are chosen, the summary says so, with a Change button.
  An empty list is never saved, so it cannot replace a good backup
- **WebDAV sync on a schedule**: Nextcloud, ownCloud, Yandex Disk, a NAS — every day, on chosen days of the week
  or every N days at a set time, optionally only over Wi-Fi; a folder per phone, keeps the last versions (10 by default),
  a missed send is made up as soon as possible;
  on a new phone open the list straight from the server
- **History** (button ≡): every install, update (with the old and the new version) and uninstall by day, also of what happened while AppShelf was closed. Search by name, package or version, choose the kind and the period; tap an entry for the app card, where an uninstalled app can be installed again, with its tags, note and rating still there. If Android did not report an uninstall, the entry says when AppShelf noticed it. Hold an entry to delete the history of that app, or delete all of it. System apps are left out. "History" beside the dates in the app card shows only that app. Older entries, also updates, can be added from the lists of this phone on the server or in the folder of the local backup, and this phone can be compared with another one that has its list there
- **Uninstalled apps** stay in the app list: the "Uninstalled" chip shows them in place of the installed ones, together with the filters for sources, tags, favourites, ratings and notes and with an order of their own, and the search finds them too. The app card has their note, tags, rating and links and installs them again. Their icon is gone with the app, so they have a letter; an app that Android 15 or later has only archived keeps its icon and is marked "archived". "by" before a date means that Android did not tell when the app was uninstalled, only that it was gone by then. They never get into saved lists. "Forget", in the card or for several selected apps, takes them off the list; menu ⋮ → Uninstalled apps sets whether that also deletes the history, or the note, tags, rating, favourite mark and links too (all but the tags then also on your other phones that share them), and can switch all of it off. Forgotten by mistake? As long as the app is in the history, its card there puts it back. Deleting the history of an app takes it off this list too
- **Updates from GitHub**: for apps with a GitHub link AppShelf checks the latest release (every 6 hours) — "1.11 → 1.12" in the list, an "Updates" chip and "Update to …" in the app card, which downloads the APK for this phone's processor and installs it; "Update all (N)" in the summary updates them in a row — apps installed by AppShelf itself update without a confirmation window (Android 12+)
- **APK backups**: copies of apps you cannot get anywhere else (installed from APK files, or all apps) on the WebDAV server or in a folder; split apps are packed into one .apks; only changed versions are uploaded, optionally with every scheduled send; on a new phone "Install from the backup" (also in "Install all one by one")
- **Select several apps** (long-press a row, or button ≡ → Select apps): save only them (a list file or APK copies), mark them as favourites, tag them, uninstall them one after another, leave out of / put back into the list, share. With the "Uninstalled" chip on, uninstalled apps can be tagged, marked and forgotten
- **App settings backup**: save all AppShelf settings to a file, to the folder of the local backup or to this phone's folder on the WebDAV server (with or without the WebDAV password) and restore them — on this phone or another. Each phone keeps its own folder name on the server, and a stored password is forgotten if the restored settings are for another server or login. Restoring never lowers how many versions of the lists this phone already keeps
- **Favourites**: one tap on the heart in the app card marks the apps you care about most, and the "Favourites" chip shows only them; they have a small heart in the list, are saved with it (JSON, CSV, Markdown) and shared by your phones via WebDAV or a backup folder. Nothing else changes for these apps
- **Notes** in the app card — why you need the app, which account, what to set up; they travel with the list and via WebDAV or a backup folder to a new phone and are searchable; an icon in the list marks the apps that have one
- **Ratings** in the app card — 1 to 5 stars with one tap, with or without a note; shown in the list, saved with it (JSON, CSV, Markdown) and shared by your phones via WebDAV or a backup folder
- **Where to download**: your own links for each app (GitHub, Telegram, a site…) in the app card, saved with the list
  and shared by all phones via WebDAV or a backup folder; plus a shared [link catalog](https://github.com/Xtratter/appshelf-sources) on GitHub, which can also say what kind an app is (`"category"` beside its `"links"`; "Links for the catalog" on the Save page writes it for the apps whose suggested tag tells it);
  a GitHub link installs the APK from the latest release right in AppShelf, as does a direct .apk link; GitHub / GitLab / Codeberg links can also go to Obtainium. In restore mode an APK backup comes first (unless it is older than the version in the list and there is a direct link or a store), then the link, then the store
- **Long-press help**: hold a finger on a button or item to see what it does
- **One button for the main actions**: ≡ at the bottom right opens a menu with Save, Restore, Select apps and History. Save and Restore are pages of their own that stay open until you leave them. The Save page begins with the app list — when and where it was last saved, which apps go into it, and its one main button — and lists below it the automatic backups (WebDAV, local backup) and what else can be saved (APK backups, the app settings, your links for the catalog), each with its state. Once they are set up, WebDAV, the local backup and the APK backups have a button that does it now; how a send or a local backup went shows in the same row. The Restore page opens a saved list from a file, from the server or, once it is set up, from the folder of the local backup, and brings back the app settings from any of them; it closes when a list is opened
- **Local backup**: save the list as JSON to a folder on the phone (keeping up to 50 timestamped versions, or overwriting one file) or a single file (a cloud drive, a memory card…) — on a schedule (daily, on chosen days of the week, or every N days), when AppShelf opens, or both; needs no internet, unless the folder or file belongs to a cloud app, and missed runs are caught up later. While a saved list is being restored, nothing is saved on opening. After a new installation the last list from before it stays in the folder, and also on the WebDAV server, if it has apps that the phone lacks; a single file is then only replaced after a question
- **Several phones without a server**: give their local backups the same folder, for example through Syncthing. Each phone keeps its own lists there, and every phone can open the lists of the others, compare itself with them and restore their settings. Turn on "Share notes, ratings, favourites and links with other phones" to keep these the same on all of them: a file `links.json` in the folder, as on the WebDAV server, also with what you have noted about apps left out of the list. A `links.json` of another program is left alone, and AppShelf says so, as it does if sharing stops because the folder is gone or access to it is lost. Each phone needs a name of its own, which you can set in the local backup window; its older lists stay its own if you change it, and AppShelf tells you if another phone uses the same one. Folders of other storage apps work too if the app lets you choose a folder; if it cannot be reached, a scheduled save is tried again later, after a day of failures only at the scheduled times. Before the list of another phone changes your notes, ratings, favourites, links or tags, AppShelf asks
- **Restore mode**: open a saved list — see how many apps are missing, show only those, filter them by source, tag, favourites, rating or note, and tap to install each from its store — or **install all one by one**: AppShelf opens each missing app in turn and moves on as soon as it is installed
- **Edit a saved list**: open it and tap Edit list to add apps from this phone or remove some, then save it to the same file (on the phone or on the WebDAV server) or as a new one
- **Haptic feedback** like a Taptic Engine: crisp clicks on buttons, a double click on success, a thud on errors; strength or off in menu ⋮ → Vibration
- **Material 3 Expressive design**: tonal surfaces, a hero summary card with a big count, list rows in rounded groups, large buttons that change shape when pressed, filter chips and a floating button that opens the menu of the main actions; the surfaces are slightly translucent (Theme → Transparency switches it off)
- **Soft edges**: the list fades into a progressive blur under the top bar and at the bottom of the screen, and so do scrolling windows (Android 12+; older versions fade without blur)
- **List view**: compact (one line per app), normal (with the date, APK size, package, source and tags), or detailed (a card with version, install and update date and size, each with its name, all tags, the text of the note, where to download the app, and a mark if there is an APK backup of it); menu ⋮ → List view
- **Themes**: follow system (default), light, dark, graphite, AMOLED black; colors follow the wallpaper (Android 12+); menu ⋮ → Theme

## Download

Ready-made APKs are on the [Releases](https://github.com/Xtratter/appshelf/releases) page. Android 8.0 or newer is required.

## Permissions

- `QUERY_ALL_PACKAGES` — without it Android 11+ shows an app just a few of the installed apps.
- `INTERNET`, `ACCESS_NETWORK_STATE` — only for what you set up or ask for yourself: your WebDAV server, the link catalog, updates and APKs from the links of your apps, the table of F-Droid's categories when you ask for it, and Google Play when you tap "Ask Google Play".
- `REQUEST_INSTALL_PACKAGES` — to install an APK from a direct link (Android still asks you to confirm each install).
- `REQUEST_DELETE_PACKAGES` — to uninstall an app from its card (Android asks you to confirm).
- `VIBRATE` — for haptic feedback (can be turned off).
- `RECEIVE_BOOT_COMPLETED` — to restore the sync and local backup schedules and the daily look for changes after a reboot.

## How it works

Everything comes from Android's `PackageManager`: `firstInstallTime` / `lastUpdateTime` for the dates, the APK files of an app
for its size (without its data; no permission needed) and
`getInstallSourceInfo()` (Android 11+) for the installer and the app that started an APK installation.
Android tells a closed app only that another app was uninstalled. So the history gets the exact time of an uninstall, and installs and
updates are found by comparing the phone with the last look, with the dates that Android keeps: when AppShelf opens, at every
uninstall, with every scheduled backup and once a day. The history stays on the phone.
Files are written through the system file picker (Storage Access Framework), so no storage permission is needed.

```
app/src/main/java/io/github/xtratter/appshelf/
├── Apps.kt           ← reading installed apps
├── Model.kt          ← AppInfo and Source (installer package → store)
├── ListFile.kt       ← sorting by name and JSON / CSV / Markdown files
├── AppSort.kt        ← the other orders of the list on the screen and its headings
├── ListEdit.kt, ListEditDialog.kt ← editing an opened saved list
├── Tags.kt, TagStore.kt, TagDialogs.kt ← tags: logic, storage, windows; Chips.kt — order and filter chips; ListRows.kt — filtering and the rows
├── Suggest.kt, SuggestDialog.kt ← suggesting tags by the kind of app: rules, window
├── PlayCategory.kt, PlayRun.kt, PlayCategories.kt, PlayDialog.kt ← the kinds of apps from Google Play: mapping, answers, windows
├── PlayApi.kt, PlayAccount.kt, PlayDevice.kt, Proto.kt ← the requests to Google Play, from Zero Apps
├── FdroidTable.kt, FdroidCategories.kt, FdroidDialog.kt ← the kinds of apps from F-Droid: the table, its download, the window
├── SaveChoice.kt     ← what goes into the saved list: ticked apps or tags, apps left out
├── Reviews.kt, ReviewStore.kt ← notes, ratings and favourites: logic, storage; NoteDialog.kt, Stars.kt, Heart.kt — the note window, the stars and the heart
├── Links.kt, LinkStore.kt, LinkSync.kt ← links to sources: your own, the catalog; the shared links.json with links, notes, ratings and favourites
├── ReadFile.kt, TakeOver.kt ← what can be wrong with a file, the newest of several lists; asking before another phone's list changes your notes
├── Place.kt          ← what phones share, on the server or in a folder; FolderPlace.kt — the files in the folder of the local backup
├── WebDav.kt         ← small WebDAV client (PUT, GET, PROPFIND, MKCOL)
├── Schedule.kt       ← when the next scheduled backup or send is due
├── Sync.kt           ← WebDAV alarm → send; waits for network if needed; SyncDialog.kt — settings
├── LocalBackup.kt    ← offline scheduled & on-launch local backup (folder with versions or single file); LocalBackupDialog.kt — settings
├── Store.kt          ← opening an app in its store
├── History.kt, HistoryStore.kt ← the history: what counts as an event, the database; HistoryDialog.kt — its window
├── Forget.kt, UninstalledDialog.kt ← uninstalled apps in the list: what "Forget" deletes, their settings
├── MainActivity.kt   ← list, summary, filters, saving and restore mode
├── FabMenu.kt        ← the button ≡ and its menu; SaveDialog.kt — the Save and Restore pages; SaveRows.kt — what their rows show
├── AppItemView.kt    ← a list row (drawn by hand for smooth scrolling); RowLayout.kt — where its tags and facts stand
├── DetailsDialog.kt  ← app card; CardActions.kt — which buttons it has
└── Ui.kt, Theme.kt   ← glass design and themes
```

## Building

```sh
./gradlew assembleRelease      # → release build (R8), sign it with apksigner
./gradlew installDebug         # install a debug build on a connected emulator or phone
./gradlew testDebugUnitTest    # tests: sources, sorting, file formats, tags, notes, ratings and favourites, history, schedule
```

You need JDK 17 and the Android SDK (platform 35, build-tools 35.0.0). No libraries.

## License

[GPL-3.0-or-later](LICENSE).

The code that asks Google Play (`PlayApi.kt`, `PlayAccount.kt`, `PlayDevice.kt`, `Proto.kt`) is taken from [Zero Apps](https://github.com/AbsoluteXYZero/ZeroApps) (GPL-3.0-or-later), which is itself based on AppShelf. The orders of the app list (`AppSort.kt`) come from there too.
The database of the history (`HistoryStore.kt`) follows its event log, which comes from [Installalogs](https://github.com/seoulcodingcafe/Installalogs) (GPL-3.0-or-later).

`data/categories.txt` is made by `tools/fdroid_categories.py` from the index of [F-Droid](https://f-droid.org). Which app is in which category there is data of F-Droid (fdroiddata), under the GNU Affero General Public License, version 3, and the file is under that licence too. It is not part of the APK: AppShelf downloads it when the user asks.
