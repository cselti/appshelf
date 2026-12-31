---
name: add-app-store-source
description: >-
  Use this skill when adding or updating a recognized app store or installer
  source in AppShelf (for example, Komi Store, Aurora Droid, or another store
  package ID mapped to Source).
---

# Add App Store Source

Step-by-step checklist for recognizing a new app store or installer in AppShelf.

## Steps

1. **Confirm installer package ID(s) and store link scheme**
   - Verify the exact Android package ID(s) that `PackageManager.getInstallSourceInfo()` reports as `installingPackageName`.
   - Look at how the store installs. One that opens the APK with `ACTION_VIEW` is only the *originating* package, which Android tells just to system apps: AppShelf sees the package installer (checked on Android 11 and 16). Such a store may still be the installer (Shizuku, root) or, on some phones, the initiator; then add it to `Source.PASS_ON`.
   - Confirm whether the store supports `market://details?id=<pkg>` or a dedicated HTTPS URL (e.g. `https://f-droid.org/packages/<pkg>/`).
   - An app that only installs APK files is not a store: add it to `Source.PACKAGE_INSTALLERS` (not as the first one), raise `Apps.RULES`, and skip steps 2 to 5.

2. **Update `Source` in `app/src/main/java/io/github/xtratter/appshelf/Model.kt`**
   - If the store is a variant of an existing source (for example, an F-Droid client), append its package ID to the existing `stores` list.
   - If it is a new top-level store, add a new enum entry with:
     - A string resource `R.string.src_<name>`
     - A distinct ARGB color `0xFF...`
     - Its `stores` package ID list

3. **Wire store launch intents in `app/src/main/java/io/github/xtratter/appshelf/Store.kt`**
   - Handle the new `Source` in `Store.open(...)` if it needs a dedicated URL/package intent (otherwise the `else` branch tries `market://details?id=$pkg` targeting `a.installer`).

4. **Check restore classification in `app/src/main/java/io/github/xtratter/appshelf/RestorePlan.kt`**
   - Verify `RestorePlan.hasStorePage(a)` returns the intended value (`true` for stores with their own app page, `false` only for `APPSHELF`, `KOMI`, `APK`, `PREINSTALLED`, `UNKNOWN`).
   - A store that cannot open an app by its package name also belongs in `ApkBackup.NO_STORE` and in `DetailsDialog.storeName`, or its apps silently leave the backup of apps from APK files.

5. **Add bilingual strings (only if adding a new `Source` enum entry)**
   - Add `src_<name>` to both:
     - `app/src/main/res/values/strings.xml` (English)
     - `app/src/main/res/values-ru/strings.xml` (Russian)

6. **Add or update unit tests**
   - `app/src/test/java/io/github/xtratter/appshelf/ListFileTest.kt`: verify `Source` detection in `detectsSources()`.
   - `app/src/test/java/io/github/xtratter/appshelf/RestorePlanTest.kt`: verify `RestorePlan.wayOf(...)` / `hasStorePage(...)` behavior.

7. **Update documentation (for new top-level stores)**
   - Update the supported stores list in `README.md`, `README.ru.md`, `fastlane/metadata/android/en-US/full_description.txt`, and `fastlane/metadata/android/ru-RU/full_description.txt`.

8. **Verify**
   - Run `./gradlew testDebugUnitTest assembleRelease`.
   - Write new/edited code comments in English only.
   - Do **not** run `git push` or create a PR — leave commits local for the user.
