#!/usr/bin/env python3
"""Make the table of app categories that AppShelf can download, from the index of F-Droid.

    python3 tools/fdroid_categories.py              # downloads the index (about 80 MB) into a temporary folder
    python3 tools/fdroid_categories.py --index FILE # uses an index-v2.json that is already there

It writes data/categories.txt: for every app that F-Droid knows, which of AppShelf's own categories (Category in
Suggest.kt) it is. The file is not in the APK: AppShelf downloads it from the main branch of the repository when the
user asks for it (FdroidCategories.kt), and suggests tags by it.

Run it from time to time, at least before a release, and commit the result. The index itself is never committed.

A category of F-Droid that is not in the table below stops the script: decide what it is, add it here, and add a new
category to Suggest.kt (with names in both languages) if none of ours fits. Standard library only.

The data comes from https://f-droid.org (fdroiddata, AGPL-3.0); see the note at the top of the file it writes.
"""
import argparse
import datetime
import json
import os
import sys
import tempfile
import urllib.request

INDEX = "https://f-droid.org/repo/index-v2.json"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data", "categories.txt")

# The ids of Category in Suggest.kt, in its order: the sections of the file are in this order.
OURS = ["games", "music", "video", "photos", "social", "news", "maps", "productivity", "accessibility", "tools", "finance",
        "shopping", "health", "education", "books", "travel", "food", "weather", "sports", "lifestyle", "design", "vehicles",
        "personalization", "security", "development", "internet", "media"]

# Ours that say little: many apps are also this. The first of them wins only if an app has nothing else.
GENERAL = ["productivity", "media", "internet", "tools"]

# F-Droid's wide categories. An app usually has a finer one too, and that one says more: these count only without it.
WIDE = {
    "System": "tools",
    "Internet": "internet",
    "Multimedia": "media",
    "Science & Education": "education",
    "Connectivity": "tools",
    "Security": "security",
    "Sports & Health": "health",
    "Reading": "books",
    "Writing": "productivity",
    "Navigation": "maps",
    "Development": "development",
    "Phone & SMS": "social",
    "Graphics": "design",
    "Theming": "personalization",
}

# F-Droid's fine categories. None: says nothing about what the app is for, no tag is suggested.
FINE = {
    "Accessibility": "accessibility",
    "AI Chat": "productivity",
    "Alarm Clock": "tools",
    "Ambient Sound": "music",
    "App Manager": "tools",
    "App Store & Updater": "tools",
    "Audiobook": "books",
    "Battery": "tools",
    "Bookmark": "internet",
    "Browser": "internet",
    "Calculator": "tools",
    "Calendar & Agenda": "productivity",
    "Camera": "photos",
    "Cast": "media",
    "Clipboard": "tools",
    "Clock": "tools",
    "Cloud Storage & File Sync": "tools",
    "Code & Forge": "development",
    "Contact": "productivity",
    "Dice": "games",
    "Diet": "health",
    "Digital Wellbeing": "health",
    "DNS & Hosts": "security",
    "Download": "internet",
    "Draw": "design",
    "Ebook Reader": "books",
    "Email": "social",
    "Emergency Action": "tools",
    "Emulator": "games",
    "File Encryption & Vault": "security",
    "File Manager": "tools",
    "File Transfer": "tools",
    "Finance Manager": "finance",
    "Firewall": "security",
    "Flashlight": "tools",
    "Forum": "social",
    "Gallery": "photos",
    "Game Helper": "games",
    "Habit Tracker": "lifestyle",
    "Health Manager": "health",
    "Icon Pack": "personalization",
    "Inventory": "productivity",
    "Keyboard & IME": "tools",
    "Launcher": "personalization",
    "Local Media Player": "media",
    "Location Tracker & Sharer": "maps",
    "Lyrics": "music",
    "Market & Price": "finance",
    "Medication": "health",
    "Meditation": "health",
    "Mental Health": "health",
    "Messaging": "social",
    "Music Practice Tool": "music",
    "Network Analyzer": "tools",
    "News": "news",
    "Note": "productivity",
    "Notification": "tools",
    "OCR": "tools",
    "Online Media Player": "media",
    "Pass Wallet": "tools",
    "Password & 2FA": "security",
    "Podcast": "music",
    "Public Transport": "maps",
    "Push": "tools",
    "Radio": "music",
    "Recipe Manager": "food",
    "Recorder": "media",
    "Religion": "lifestyle",
    "Remote Access": "tools",
    "Remote Controller": "tools",
    "Schedule": "productivity",
    "Shopping List": "shopping",
    "Social Network": "social",
    "Speech Recognizer": "tools",
    "Stopwatch": "tools",
    "Task": "productivity",
    "Text Editor": "productivity",
    "Text Encryption": "security",
    "Text to Speech": "tools",
    "Time Tracker": "productivity",
    "Timer": "tools",
    "Translation & Dictionary": "books",
    "Unit Convertor": "tools",
    "Visual Novel": "games",
    "Voice & Video Chat": "social",
    "Volume": "tools",
    "VPN & Proxy": "security",
    "Wallet": "finance",
    "Wallpaper": "personalization",
    "Weather": "weather",
    "Workout": "health",
}


def ours(category):
    """Our category for one of F-Droid's, and whether F-Droid's is a wide one. Every kind of game is a game."""
    if category.endswith(" Game"):
        return "games", False
    if category in FINE:
        return FINE[category], False
    if category in WIDE:
        return WIDE[category], True
    raise KeyError(category)


def best(mapped):
    """
    The one that says most about the app: any other before a GENERAL one, then the one that is there most often. F-Droid
    lists the categories of an app by the alphabet, so their order means nothing.
    """
    special = [c for c in mapped if c not in GENERAL]
    if special:
        return max(special, key=lambda c: (special.count(c), -OURS.index(c)))
    return min(mapped, key=GENERAL.index, default=None)


def pick(categories):
    """Our category for an app: from its fine categories if there are any that we have one for, otherwise from the wide ones."""
    fine, wide = [], []
    for c in categories:
        mapped, is_wide = ours(c)
        if mapped is not None:
            (wide if is_wide else fine).append(mapped)
    return best(fine) or best(wide)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--index", help="an index-v2.json that is already downloaded")
    parser.add_argument("--out", default=OUT)
    args = parser.parse_args()

    for target in list(WIDE.values()) + list(FINE.values()):
        if target is not None and target not in OURS:
            sys.exit(f"'{target}' is not a category of AppShelf: add it to OURS here and to Category in Suggest.kt")

    if args.index:
        with open(args.index, encoding="utf-8") as f:
            index = json.load(f)
    else:
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, "index-v2.json")
            print("downloading", INDEX, file=sys.stderr)
            urllib.request.urlretrieve(INDEX, path)
            with open(path, encoding="utf-8") as f:
                index = json.load(f)

    unknown = set()
    by_category = {c: [] for c in OURS}
    without = 0
    for package, entry in index["packages"].items():
        categories = entry.get("metadata", {}).get("categories", [])
        try:
            mapped = pick(categories)
        except KeyError as e:
            unknown.add(e.args[0])
            continue
        if mapped is None:
            without += 1
        else:
            by_category[mapped].append(package)
    if unknown:
        sys.exit("F-Droid has categories that this script does not know: " + ", ".join(sorted(unknown)) +
                 "\nAdd each to WIDE or FINE (None if it says nothing), then run again.")

    day = datetime.datetime.fromtimestamp(index["repo"]["timestamp"] / 1000, datetime.timezone.utc).strftime("%Y-%m-%d")
    lines = [
        "# AppShelf-categories 1",
        f"# index: {day}",
        "# The categories of apps, made by tools/fdroid_categories.py from the index of F-Droid of that day.",
        "# Which app is in which category of F-Droid is data of F-Droid (https://f-droid.org, fdroiddata),",
        "# licensed under the GNU Affero General Public License, version 3. This file, derived from it, is under",
        "# the same licence. [id] is a category of AppShelf, the lines after it are the packages of its apps.",
    ]
    total = 0
    for c in OURS:
        if by_category[c]:
            lines.append(f"[{c}]")
            lines.extend(sorted(by_category[c]))
            total += len(by_category[c])
    with open(args.out, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")
    print(f"{total} apps in {sum(1 for c in OURS if by_category[c])} categories, {without} without one, index of {day}")
    for c in OURS:
        print(f"{len(by_category[c]):6d}  {c}")


if __name__ == "__main__":
    main()
