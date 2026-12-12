# Changelog

All notable changes to ZFile. Versions before 0.9.2 were local experiments and are not listed.

## 0.17.2

Building the index no longer makes the app stutter.

- The index database now uses WAL, and the UI only reads cached counters instead of querying
  the table, so no screen blocks on the writer.
- Progress notifications are throttled to one per second.
- Diagnostic logging writes on its own low-priority thread and drops bursts.
- Directories are grouped into single shell calls: process spawns drop from ~200 to ~20 and a
  full rebuild went from 56 s to 47 s.
- The build yields briefly between batches, and the file watcher stands down while a build runs.
## 0.17.1

Bottom bars now ride above the keyboard on every screen (browser strip, search status line,
archive status line, editor toolbar) by taking the larger of the navigation-bar and IME insets.
The diagnostic log no longer records every successful `find` call made while indexing, which
keeps it small.

## 0.17.0

Search got a real index.

- Index is FTS4 based: a metadata table plus a contentless FTS table keyed by the same id, so
  queries use `MATCH` instead of `LIKE '%q%'`.
- Tokens include character bigrams for CJK runs, so a mid-name search on a Chinese filename works.
- Queries build an FTS expression (ASCII → prefix, CJK → bigram phrases) and fall back to `LIKE`
  when nothing matched.
- Measured on device: ASCII prefix 5–9 ms, LIKE fallback ~60 ms, on 71 k rows.
- New index page (overflow menu): state, absolute and relative age, scope, refresh / rebuild /
  delete, plus the two toggles.
- `am start ... --es search <query>` opens the search screen prefilled.

## 0.16.0

- Index builds moved into a foreground service with a live progress notification and a cancel
  action, so they survive the app leaving the screen.
- In-app strip shows `building index… N items [cancel]`.
- A complete index is never rebuilt on launch; an interrupted one is flagged as incomplete.
- New *refresh* operation: rows carry a generation stamp, so a rescan upserts in place and sweeps
  what disappeared — the index stays queryable throughout, unlike a rebuild.
- Search screen shows how old the index is.

## 0.15.0

- Full-storage index by default (every file), with "common file types only" kept as a switch.
- Fixed the Android subtree being scanned twice.
- Chunked walking so no single `find` result is held in memory; one background-priority thread;
  commit every 2000 rows; generation-based sweeping.
- `IndexWatcher`: bounded FileObserver set with debounce and burst protection.
- Settings: build-on-launch switch, index size, delete index.

## 0.14.0

- Index filters by a ~150-extension whitelist and reaches `Android/data` / `Android/obb` through a
  single privileged `find` instead of a `java.io` walk.
- Delete index.
- APK / APKS / XAPK / APKM installation: system installer, silent `pm install` via Shizuku,
  allow-downgrade variant, `pm install-multiple` for bundles.

## 0.13.0

- First local index (SQLite) and a built-in text/script/code editor with wrap, live size/line count
  and shell-write fallback.

## 0.12.0

- Dedicated search screen: inline field, type-filter chips, results streamed while the walk runs,
  cancelled the moment the query changes or the screen is left.
- Icon view/sort panel (detailed / compact / grid / hidden, name / size / date / type / order).
- Folder rows show their child count or `empty`.
- Toolbar order: search, view/sort, overflow.

## 0.11.0

- Bundled 7-Zip engine rebuilt from upstream **26.06**.
- Toolbar gains a search icon and a view/sort icon.

## 0.10.0

- Thumbnails for images, video frames and APK icons.
- Appearance settings: thumbnails, file-type badges, three folder icon styles, Material You
  dynamic colour.
- Determinate progress when opening an entry inside an archive.

## 0.9.3

- New launcher icon: adaptive, monochrome layer for themed icons, legacy PNG fallbacks.
- Recent-folders chip in the bottom strip.
- Status/navigation bar icons follow the theme's light/dark state.

## 0.9.2

First usable build: browser, compress/extract, Shizuku privilege, 7-Zip 25.01 engine.
