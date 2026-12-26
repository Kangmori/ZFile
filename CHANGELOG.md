# Changelog

All notable changes to ZFile. Versions before 0.9.2 were local experiments and are not listed.

## 0.21

- App icon: redesigned as an Obsidian Prism geometric `Z` Adaptive Icon (dark graphite
  base with subtle cyan ambient glow, precision prism beam, monochrome themed icon, and
  regenerated legacy mipmap PNGs).
- Architecture & tests: extracted `BrowserState`, `ClipboardStore`, and `ArchiveTree`
  from the activity layer and added 17 offline JVM unit tests covering navigation state,
  clipboard counting, archive tree building, extension/rename helpers, FTS tokenization,
  and filesystem path safety.
- Archive workflow: added hierarchical directory browsing with pill breadcrumbs in
  `ArchiveActivity`, integrated `7z t` integrity verification (with password caching and
  `-p***` log masking), expanded `ACTION_VIEW` MIME types, and added `ACTION_SEND`
  share reception.
- Material Design 3 UI: refreshed all screens with M3 Expressive components (dynamic
  color, rounded tonal icon containers, pill title & breadcrumbs, bottom sheets,
  segmented settings cards with `MaterialSwitch`, pill search bar, and hero About card).
  Fixed dynamic color toggle to take effect immediately on `recreate()` and hid it below
  Android 12.
- UX & ergonomics: cleaned up the Locations sheet (per-row bookmark removal, removed
  duplicate labels and empty placeholder), smart Home toggle and toolbar icon visibility,
  preserved extensions when creating or renaming files, allowed compressing single
  folders, kept New folder/file in the FAB menu alongside clipboard actions, clickable
  clipboard status bar, format-aware compression options, copyable Properties dialog,
  search clear/IME/long-press sheet cleanup, find-bar Back handling and Save & exit in
  the text editor, and removed the global Reset menu from settings sub-pages. Fixed a
  null-unboxing crash on the Home navigation icon.

## 0.20.9

- Index & FTS4: switched the FTS4 table to support proper deletion on rescan/remove/clear
  (schema v4, resetting stale metadata on upgrade), fixed the inverted shell-indexing
  return value that triggered a redundant Java walk, reset cached counts on delete,
  isolated `IndexWatcher` to the main process, escaped `LIKE` wildcards, lowercased FTS
  ASCII tokens, and respected the index switch everywhere.
- Filesystem, shell & exports: prevented `createFile` from truncating existing files
  under a privileged shell, blocked self/descendant copy and move recursion, fixed root
  double-slash paths and filename whitespace trimming in shell listings, switched
  Shizuku shell execution to `sh` with concurrent stdout/stderr pumps, isolated exported
  cache files by path hash with recursive pruning and sanitized incoming filenames, and
  moved restricted file materialization off the UI thread.
- Archives: masked passwords in diagnostic logs (`-p***`), added `--` before archive
  paths, counted extracted entries directly from 7-Zip output, skipped double
  decompression for streaming formats, preserved unlocked passwords across preview and
  extraction, short-circuited password errors without falling back, fixed directory
  selective extraction and `zip4j` resource closing, and handled incoming `ACTION_VIEW`
  zip intents.
- Editor: fixed automatic encoding detection (UTF-8 / GBK), stopped live find from
  stealing focus, restored horizontal scrolling and fling when word wrap is off, aligned
  line numbers with editor top padding, replaced multi-pass highlighting with a
  single-pass theme-aware highlighter, supported saving back to `content://` URIs and
  temp-file privileged writes, enforced the max file size on external intents, and
  cleaned up callbacks on destroy.
- Browser, buckets, search & settings: fixed MediaStore bucket pagination and counting
  on Android 11+, fixed bucket Back navigation, resume preservation, cold-start deep
  links, and sort/refresh actions, added sort-by-type in regular folders, fixed
  thumbnail disk cache keys and async clearing, fixed `DiffUtil` selection clearing and
  grid font sizing, stopped background status-bar ticks and Settings index-refresh timer
  leaks, fixed light-theme search chip contrast, opened archives from search directly in
  the archive viewer, removed duplicate archive settings from File handling, and
  localized index row counts.

## 0.20.8

- The index switch is respected everywhere. With it off, launching the app no longer rebuilds
  the index, the index actions in settings point back at the switch, and a search with no
  index scans the current folder instead of starting a build.
## 0.20.7

- Scrolling works in editing mode too: vertical drags are handled by the editor itself
  (previously only the read-only state scrolled, the editable one just moved the caret),
  and both states share the same inertial fling.
- Entering a folder from the home page keeps the saved view mode again; the home page is
  the only place forced to a grid.
- The editor no longer shows an empty failure toast when the system restores it without a
  file (for example right after an update); it simply closes.
- Unlocking the editor no longer jumps back to the first line: the caret and the scroll
  position are saved and restored around the lock switch.
- In editing mode a drag now only scrolls. Touches are consumed by the gesture layer, so
  the word selection and long-press magnifier no longer pop up while swiping; a tap places
  the caret and opens the keyboard, and a still long press selects the word under the finger.
## 0.20.6

- The text view scrolls with inertia again: a quick swipe keeps going after the finger
  lifts, in read-only and editing mode alike.
- A wide, draggable scrollbar on the right edge jumps through long documents quickly.
- The bottom bar reads "cursor line N column M". Those numbers are the caret position;
  they are rebuilt on every move instead of being appended repeatedly.
- Gutter numbers count logical lines even with word wrap on.
- Unlocking the editor accepts typing again (the read-only key listener had replaced the
  text one).
## 0.20.5

- Archive settings gain the 7z dictionary size (auto / 16 / 32 / 64 / 128 MB) and the
  compression thread count (auto / 1 / 2 / 4 / 8), passed to the engine as `-md` and
  `-mmt`. The full command is written to the diagnostic log.

## 0.20.4

- Huge folders stay responsive: rows carry stable ids, a replacing submit diffs once the
  list passes a few hundred entries, and the list drops change animations with a deeper
  view cache. Checked against a 3000 entry folder.

## 0.20.3

- Thumbnails are cached on disk (app cache, keyed by path, mtime, size and width, 64 MB
  soft cap, oldest dropped first). The file settings page shows the cache size and
  clears it on tap.

## 0.20.2

- Search results highlight the matching characters in each name.

## 0.20.1

- The editor draws line numbers in a gutter and reports the caret as line:column.
- Files are decoded by sniffing a BOM, then strict UTF-8, then GBK; the encoding menu
  re-reads as UTF-8, GBK or GB18030 and saving uses that charset.
- Strings, comments, numbers and keywords are coloured shortly after typing stops.

## 0.20.0

- The editor can find and replace: next/previous match, replace one, replace all,
  with a match counter in the status bar.

## 0.19.5

- The floating button no longer appears on the home page or inside a media bucket.
- Every item sheet gains "open containing folder", which jumps to the parent and
  selects the file.
- Long-pressing a search hit reveals it in its folder.

## 0.19.4

- Media buckets open inside the browser like folders: same toolbar, selection bar,
  status bar and file operations. The separate bucket screen is gone.

## 0.19.3

- Internal storage, the root and Android/data behave as entry points: they open, but
  refuse file operations.
- Bucket contents are ordinary files: view mode and sort are switchable, and a long
  press offers the full operation sheet.
- Nothing caps a bucket; lists page through the whole collection.

## 0.19.2

- Long-pressing an icon selects the item in grid view.
- Home buckets carry their own glyphs and cannot be operated on as folders.
- Bucket lists page instead of stopping at 2000 rows.

## 0.19.1

- Tapping the icon in grid view opens the item instead of entering multi-select.

## 0.19.0

- One opening path for every entry point: text to the built-in editor, everything
  else to the platform default handler, with a chooser only as a fallback. Files that
  cannot be read directly are exported to the app cache first, and that cache is
  pruned.
- The editor appears in the system open-with list, opens read only with a padlock in
  the toolbar, and writes through the shell after an explicit unlock.
- The view/sort panel highlights a pick immediately.
- The index has a master switch and an auto refresh interval.
- The crumb root is Home, /system is gone, /data became Android/data, and the home
  page is a grid of MediaStore buckets.
- Larger icons in both grid and list; copy appends to the clipboard.

## 0.18.4

- The index service refuses a second build while one is running and says so.
- Bottom bar shows `free / total` only.

## 0.18.3

- Pull down has three stops: release to refresh, then a "keep holding" countdown of
  three seconds, then release to refresh the index. Sliding back up steps down again.

## 0.18.2

- Pull stops are distance based (72 dp refresh, 140 dp index) instead of timed.
- Bottom bar shows storage usage of the current volume.
- PDF thumbnails, list row height (compact/normal/tall), 7z solid mode, a default
  compression level, and a confirmation when leaving during an operation.

## 0.18.1

- New settings pages: general (home folder, pull-to-refresh switch, overwrite
  confirmation, delete sources after compressing) and archives (default format, zip
  confirmation threshold).
- Interface gains list font size and a switch to hide the floating button.

## 0.18.0

- One status bar under the breadcrumb for every dynamic operation: transfers, index
  builds and the clipboard, each with its own action.
- Long-pressing the floating button packs the clipboard straight into a zip, asking
  first above a configurable size.

## 0.17.9

- Rows in the clipboard fade while the clipboard is in cut mode.
- The clipboard strip gains a paste button and moves below the breadcrumb.

## 0.17.8

- Folders in the clipboard panel expand on a tap of the row; children are read-only
  and capped at five.
- Text files always open in the built-in editor, which now runs in its own process.

## 0.17.7

- Clipboard rows show a type badge, a remove cross, and expandable folders.
- Opening a file uses the platform default handler first, falling back to our own
  chooser only when nothing claims the type.

## 0.17.6

- Pull-to-refresh (release to reload) and a held pull to refresh the index.
- The floating button offers new folder / new text file, and becomes a clipboard
  action list when something is pending.
- Settings pages gain a reset-to-defaults action.

## 0.17.5

- Favourites move to the toolbar title: tapping it opens favourites and common places.
- Overflow menu down to refresh, jump to path, bookmark, settings, about.
- File handling gains show item count, modified time and file size switches.

## 0.17.4

- Settings split into two levels: a category list, then one page per category.

## 0.17.3

- Restored the index progress strip and made the counters persist across launches.
- Settings regrouped into interface / file handling / permissions / index.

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
