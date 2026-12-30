---
name: release-version
description: >-
  Use this skill when preparing an AppShelf version bump, changelog update,
  Fastlane release notes, or F-Droid metadata update following the repository's
  two-commit release convention.
---

# Release Version

Follows AppShelf's established two-commit release pattern (release commit + tag, followed by F-Droid metadata commit).

> **Safety rule**: Never run `git push` or create pull requests. Stop after creating local commits/tags (or after verification if the user did not ask to commit) and report the exact commands for the user to push.

## Steps

1. **Bump version in `app/build.gradle.kts`**
   - Increment `versionCode` by `1`.
   - Update `versionName` (e.g. `1.38.4` or `1.39.0`).

2. **Update bilingual changelogs**
   - Prepend a new `## <versionName> — YYYY-MM-DD` section to both:
     - `CHANGELOG.md` (English)
     - `CHANGELOG.ru.md` (Russian)

3. **Create Fastlane changelogs (< 500 chars each)**
   - Add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`
   - Add `fastlane/metadata/android/ru-RU/changelogs/<versionCode>.txt`

4. **Renew the table of F-Droid's categories**
   - Run `python3 tools/fdroid_categories.py` (it downloads F-Droid's index, about 80 MB, into a temporary folder) and commit `data/categories.txt` if it changed.
   - If the script stops on a category that it does not know, add it to its table first, and a new `Category` to `Suggest.kt` with names in both languages if none of ours fits.
   - The app downloads this file from the main branch, so it reaches users only after `main` is pushed.

5. **Build and verify**
   - Run `./gradlew testDebugUnitTest assembleRelease`.
   - Optionally inspect the release APK with `android analyze app/build/outputs/apk/release/app-release-unsigned.apk` (if `android` CLI is installed) to verify version, permissions, and size.

6. **Create release commit and tag (only when requested)**
   - Commit the version bump, changelogs, and Fastlane notes:
     `Version <versionName>: <short summary>`
   - Tag the release commit locally:
     `git tag v<versionName>`
   - Capture the full commit SHA with `git rev-parse HEAD`.

7. **Update F-Droid metadata in a follow-up commit** (only for a release of the original app: the file has its package name and repository, not those of the fork `io.github.cselti.appshelf`)
   - Update `docs/fdroid/io.github.xtratter.appshelf.yml`:
     - `Builds[0].versionName`: `<versionName>`
     - `Builds[0].versionCode`: `<versionCode>`
     - `Builds[0].commit`: full SHA of the release commit from step 6
     - `CurrentVersion`: `<versionName>`
     - `CurrentVersionCode`: `<versionCode>`
   - Commit message: `F-Droid metadata: <versionName>`.

8. **Hand off to the user**
   - Summarize the commits, tag, and test/build status.
   - Remind the user to push `main` and `v<versionName>` manually if they want to publish the release.
