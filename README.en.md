# ZFile

**English** | [简体中文](README.md)

A file manager and archive tool written from scratch for **Android 17 (API 37)**.

- **minSdk 24 · targetSdk 37 · compileSdk 37 · arm64-v8a**
- No Kotlin, no Compose — plain Java and the View system, so the APK stays small and cold start stays fast
- **Bring your own privilege**: no root required, the official Shizuku SDK is supported

---

## Features

### File browser

| | |
|---|---|
| Navigation | Up arrow, system back, clickable breadcrumb, jump-to-path, storage list (internal / SD card / `/` / `/data` · `/system` depending on privilege) |
| Gestures | **Tap row** = open · **Tap icon** = multi-select · **Long press** = operation panel for that item |
| Selection | Bottom bar: copy / cut / delete / rename / more (select all, invert, properties, extract, open with) |
| Views | Detailed / compact / grid, extension-coloured badges, sort by name / size / date / type, hidden-file toggle |
| Folder rows | show their child count, empty folders say `empty` |
| Bookmarks | Bottom favourites strip plus recent folders |
| Thumbnails | Images, video first frames and APK icons, in-memory LRU cache |

### Out-of-sandbox paths

`/Android/data`, `/Android/obb`, `/data` and `/system` are unreadable even with
`MANAGE_EXTERNAL_STORAGE`. When a privileged backend is available ZFile reads and writes them
through a privileged shell; when it is not, it says so instead of pretending the folder is empty.

### Archives

| Format | Extract | Create | Notes |
|---|---|---|---|
| 7z | ✅ | ✅ | native 7-Zip, AES password, `-mhe` name encryption |
| zip / jar / apk / epub | ✅ | ✅ | streaming + AES via zip4j |
| rar / rar5, including volumes | ✅ | — | native 7-Zip |
| tar, tar.gz/bz2/xz/lz4/zst | ✅ | tar only | |
| gz / bz2 / xz / lz4 / zst | ✅ | gz/bz2/xz | single stream |
| ar / deb, cpio | ✅ | — | |

- Preview before extracting; archives inside archives open on tap
- Selective extraction, extract to the current folder or a named subfolder, skip/overwrite policy, password asked only when needed
- Determinate progress while a single entry is unpacked
- Every extraction path is canonical-checked against zip-slip

### Search

Three engines, cycled with the first chip:

| Engine | Uses | Coverage | Measured |
|---|---|---|---|
| 🗂 **Local index** | ZFile's own SQLite + FTS4 | everything, including `Android/data` | 5–9 ms |
| ⚡ **System media index** | MediaStore | whatever the platform indexed | instant |
| 🐢 **Filesystem walk** | live traversal | always current, no setup | seconds |

- Results stream in; editing the query or leaving the screen cancels immediately
- Type chips: folders / apk / archives / media / documents
- The status line shows the index age: `index updated 3 h ago`

### Index

One metadata table plus an FTS4 table, joined by the same id:

```
t   (id, path, name, lname, dir, size, mtime, gen)
fts (tok)                    -- contentless; tokens = name + CJK bigrams
```

- **Chinese filenames are searchable**: `unicode61` folds a whole Han run into one token, so
  character bigrams are indexed as well (`王子维课表` → `王子 子维 维课 课表`)
- **Queries**: ASCII terms become prefixes, CJK terms become bigram phrases, and an empty result
  falls back to `LIKE`
- **Three maintenance modes**: incremental (FileObserver, sub-second), refresh (upsert in place and
  sweep what disappeared — queryable throughout), rebuild (empty and start over)
- **Foreground service**: progress notification, cancellable, survives leaving the screen
- **Measured on a real device**: 15 604 directories + 68 774 files → **71 261 rows**, **56 s**, **39 MB**
- One background-priority thread, per-directory chunks, commit every 2000 rows

### Home and buckets

The first breadcrumb is **Home**, a launcher screen rather than a folder:

```
Music · Documents · Pictures · Videos · Archives    backed by MediaStore
Internal storage · Root · Android/data              filesystem entry points
```

Entry cards refuse file operations (no long press, no selection). Once opened they behave
like any folder: the three toolbar buttons, multi-select, copy/cut/delete/rename, view and
sort, the bottom bar — all the same. Bucket lists page through `LIMIT/OFFSET` and are not
capped.

### Screen layout

```
toolbar    back · title (opens favourites and common places) · search · view/sort · overflow
breadcrumb storage > sdcard > Download
status bar transfers / index build / clipboard, one at a time, each with its action
list       tap a row to open, tap the icon to multi-select, long press for the panel
bottom     item count · privilege backend · free / total space · home
```

- **Three-stage pull**: at 72 dp "release to refresh", at 230 dp a three second
  "keep holding" countdown, then "release to refresh the index"; sliding back up
  steps the hint down again
- **Clipboard**: after copy or cut the corner button turns into a three-dot menu, a
  strip shows how much is pending, and every item can be inspected, expanded or
  dropped; rows in cut mode fade in the list
- **Long-pressing** that button packs the clipboard straight into an archive, asking
  first above the configured size

### Text editor

Tapping `.txt .md .json .py .sh .java …` (60+ extensions, plus extension-less names such as
`Makefile` or `hosts`) opens a built-in editor: monospace, wrap toggle, live byte/line count,
dirty marker and a discard prompt. Paths the sandbox cannot write fall back to the privileged shell.

### Packages

`.apk` offers the system installer or a **silent Shizuku install** (with an allow-downgrade
variant). `.apks` / `.xapk` / `.apkm` containers are unpacked and installed with
`pm install-multiple`.

### Appearance

Thumbnails on/off, file-type badges on/off, three folder icon styles (filled / outline / duotone),
Material You dynamic colour, light/dark/system theme, English and Simplified Chinese.

### Privilege backends

Chosen in settings:

1. **None** — app sandbox only
2. **Root** — `su`, probed with `su -c id`
3. **Shizuku** — the official `dev.rikka.shizuku:api` / `:provider` / `:aidl` SDK. The binder is
   the only source of truth (`Shizuku.pingBinder()` + `checkSelfPermission()`), and commands run
   through `IShizukuService.newProcess(...)` behind `ShizukuBinderWrapper`. No hand-written Parcel
   transactions, no package-name allow-list gating the feature.

---

## Build

Requirements:

- JDK 17+ (21 recommended)
- Android SDK with **platform 37** and build-tools 35+
- Gradle 8.14.7 (wrapper included)

```bash
export ANDROID_HOME=/path/to/android-sdk      # or set sdk.dir in local.properties
./gradlew :app:assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`.

If your platform directory is named `android-37.0` instead of `android-37`, create a junction or
symlink.

### Native 7-Zip engine

`tools/build-7zip-android.ps1` cross-compiles the official **7-Zip 26.06** console (`7zz`) into
`app/src/main/jniLibs/arm64-v8a/libp7zbin.so`:

```powershell
pwsh -File tools/build-7zip-android.ps1 -Abi arm64-v8a -SrcDir <7zip-src> -Verify
```

- Parses 7-Zip's own makefiles for the exact translation-unit list, so it stays faithful to the
  official build without GNU make
- The NDK can be given as a versioned directory or as the `ndk/` parent (highest installed wins)
- Static libc++/libc++abi, `max-page-size=16384` (required on Android 15+), no `libc++_shared.so`
- The result is a PIE **executable** renamed to `lib*.so` so it lands in the native library
  directory — the only place Android 10+ still allows executing from

`archive/Native7z` copies nothing: it executes `nativeLibraryDir/libp7zbin.so` directly, passes
`-w <filesDir>/tmp` (the POSIX build defaults to an unwritable `/tmp`) and always passes `-p` so it
never blocks on a password prompt.

---

## Layout

```
app/src/main/java/com/zfile/app/
├── App.java                  application, theme/locale, insets helper, diagnostic log
├── Prefs.java                preferences
├── MainActivity.java         browser, selection, file ops, compress dialog
├── SearchActivity.java       three search engines, streamed results
├── TextActivity.java         text/script/code editor
├── TextEditor.java           text detection and routing
├── ArchiveActivity.java      archive preview, selective extraction, nested archives
├── SettingsActivity.java     theme / language / privilege / appearance / index
├── AboutActivity.java        version and third-party notices
├── FileItem.java, FileAdapter.java
├── archive/
│   ├── ArchiveEngine.java    format routing, java-side readers/writers
│   └── Native7z.java         7-Zip backend (list / extract / compress)
├── index/
│   ├── FileIndex.java        SQLite + FTS4, queries
│   ├── Indexer.java          rebuild / rescan, chunked walk
│   ├── IndexService.java     foreground service with progress notification
│   ├── IndexWatcher.java     bounded FileObserver set, debounced updates
│   ├── IndexActivity.java    index page: state, age, refresh, rebuild, delete
│   └── CommonExt.java        common-extension whitelist
├── install/ApkInstaller.java apk / apks / xapk install paths
├── media/Thumbs.java         image, video and APK-icon thumbnails
├── fs/Fs.java                sandbox ↔ privileged-shell routing
└── shell/
    ├── Shell.java            backend contract
    ├── SuShell.java          su backend
    ├── ShizukuShell.java     official Shizuku SDK backend
    ├── ShizukuBinderState.java
    └── Privilege.java        single entry point, never on the main thread
```

Diagnostics go to `Android/data/com.zfile.app/files/zfile-diag.log` (rotated at 512 KB): start-up,
engine probe, privilege probes, index runs with durations, index queries with the path they took.
Successful `find` calls during indexing are not logged, so the file stays small.

---

## Third-party components

| Component | License |
|---|---|
| 7-Zip (bundled as `libp7zbin.so`, built from upstream 26.06) | LGPL-2.1 + unRAR restriction |
| unRAR | RARLAB unRAR license |
| Apache Commons Compress | Apache-2.0 |
| zip4j | Apache-2.0 |
| junrar | UnRAR license |
| XZ for Java | 0BSD |
| aircompressor (zstd/lz4) | Apache-2.0 |
| Shizuku API | Apache-2.0 |
| AndroidX / Material Components | Apache-2.0 |

---

## Roadmap

- Editor: find & replace, line numbers, encoding detection (GBK), syntax highlighting
- Search: keyword highlighting in results
- Thumbnails: on-disk cache
- Very large directories: scroll fine tuning
- Writing rar is out of scope (unRAR license restriction)

## License

MIT for this project's own code. The bundled 7-Zip binary keeps its upstream license.
