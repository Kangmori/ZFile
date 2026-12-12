# ZFile

A small, modern Android file manager and archive tool, built from scratch for **Android 17 (API 37)**.

ZFile is a clean-room rewrite inspired by the workflow of classic Android archive managers:
object-first file operations, a bottom favourites strip, and every archive format handled by a
real 7-Zip engine rather than a toy zip library.

- **minSdk 24 · targetSdk 37 · compileSdk 37 · arm64-v8a**
- Zero Kotlin, zero Compose — plain Java + the View system, so the APK stays small and cold start stays fast.
- **Bring your own privilege**: no root required, Shizuku supported through the official SDK.

---

## Features

### File browser

| | |
|---|---|
| Navigation | Up arrow, system back, clickable breadcrumb, jump-to-path, storage list (internal / SD / `/` / `/data` · `/system` when privileged) |
| Gestures | **Tap row** = open · **Tap icon** = multi-select · **Long press** = operation sheet for that item |
| Selection | Bottom action bar: copy / cut / delete / rename / more (select all, invert, properties, extract, open with) |
| Views | Detailed / compact / grid, extension-coloured badges, sort by name / size / date / type, hidden-file toggle |
| Folder rows | show how many children they hold, or `empty` |
| Bookmarks | Bottom favourites strip plus a recent-folders chip |
| Thumbnails | Images, video first frames and APK icons, with an in-memory LRU cache |

### Out-of-sandbox paths

`/Android/data`, `/Android/obb`, `/data`, `/system` are invisible to plain `java.io` even with
`MANAGE_EXTERNAL_STORAGE`. ZFile routes those paths through a privileged shell when one is available,
and tells you plainly when it is not, instead of pretending the folder is empty.

### Archives

| Format | Read | Write | Notes |
|---|---|---|---|
| 7z | ✅ | ✅ | native 7-Zip, AES password, `-mhe` file-name encryption |
| zip / jar / apk / epub | ✅ | ✅ | streaming + AES via zip4j |
| rar / rar5, incl. multi-volume | ✅ | — | native 7-Zip |
| tar, tar.gz/bz2/xz/lz4/zst | ✅ | tar only | |
| gz / bz2 / xz / lz4 / zst | ✅ | gz/bz2/xz write | single-stream |
| ar / deb, cpio | ✅ | — | |

- Preview an archive before extracting; dive into a nested archive by tapping it.
- Selective extraction (pick entries), extract to the current folder or a named subfolder,
  skip/overwrite policy, password prompt on demand.
- Opening a single entry reports determinate progress while it is unpacked to the cache.
- All extraction paths go through a canonical-path guard against zip-slip.

### Search

Three engines, cycled with the first chip:

| Engine | What it uses | Coverage | Speed |
|---|---|---|---|
| 🗂 **Local index** | ZFile's own SQLite + FTS4 index | everything the shell can see, including `Android/data` | 5–9 ms |
| ⚡ **System media index** | MediaStore | whatever the platform indexed | instant |
| 🐢 **Filesystem walk** | live traversal | always current, no setup | seconds |

- Results stream in while the walk runs; leaving the screen or editing the query cancels it immediately.
- Type filters (folders / apk / archives / media / documents) are chips, not menu entries.
- The status line tells you how old the index is, e.g. `index updated 3 h ago`.

### Index

The index is a flat SQLite table plus an FTS4 index, keyed by the same id:

```
t   (id, path, name, lname, dir, size, mtime, gen)
fts (tok)                       -- contentless, tokens = name + CJK bigrams
```

- **Tokens** are the raw name plus character bigrams of every CJK run: `unicode61` folds a whole
  Han run into one token, which would make any mid-name search on a Chinese filename fail.
- **Queries** build an FTS expression — ASCII terms become prefixes, CJK terms become bigram
  phrases — and fall back to `LIKE` when nothing matched, so odd fragments still work.
- **Two maintenance operations**, deliberately different: a *rebuild* empties the table first,
  a *refresh* upserts in place and sweeps rows that were not seen (the old index stays queryable
  the whole time).
- **Incremental updates** come from a bounded set of `FileObserver`s (roots, hot folders and
  downloader package folders, capped at 120 watchers, debounced and batched).
- Builds run in a foreground service with a progress notification, on one background-priority
  thread, committing every 2000 rows, with the tree walked in per-directory chunks so no single
  `find` result is ever held in memory.

Measured on a real device: **15 604 directories + 68 774 files → 71 261 rows, 56 s, 39 MB**,
queries 5–9 ms.

### Text editor

Tapping a text, script or code file opens it in a built-in editor: monospace, wrap toggle,
live size/line count, dirty marker, discard prompt. Saves go through `java.io`, and fall back to a
base64 pipe over the privileged shell for paths the sandbox cannot write.

### Package install

`.apk` opens a chooser: system installer, or silent install through the privileged shell
(with an allow-downgrade variant). `.apks` / `.xapk` / `.apkm` bundles are unpacked and installed
with `pm install-multiple`.

### Appearance

Thumbnails on/off, file-type badges on/off, three folder icon styles (filled / outline / duotone),
Material You dynamic colour, light/dark/system theme, English and Simplified Chinese.

### Privilege

Three backends, chosen in settings:

1. **None** — app sandbox only.
2. **Root** — `su`, probed with `su -c id`.
3. **Shizuku** — the official `dev.rikka.shizuku:api` / `:provider` / `:aidl` SDK.
   The binder is the only source of truth: `Shizuku.pingBinder()` + `Shizuku.checkSelfPermission()`,
   and commands run through `IShizukuService.newProcess(...)` behind `ShizukuBinderWrapper`.
   No hand-written Parcel transactions, no package-name allow-list gating the feature.

---

## Build

Requirements:

- JDK 17+ (JDK 21 recommended)
- Android SDK with **platform 37** and build-tools 35+
- Gradle 8.14.7 (a wrapper is included)

```bash
export ANDROID_HOME=/path/to/android-sdk      # or set sdk.dir in local.properties
./gradlew :app:assembleRelease
```

The release APK lands in `app/build/outputs/apk/release/`.

If your platform directory is named `android-37.0` rather than `android-37`, create a directory
junction/symlink, or let the SDK manager resolve it.

### Native 7-Zip engine

`tools/build-7zip-android.ps1` cross-compiles the official **7-Zip 26.06** console (`7zz`) into
`app/src/main/jniLibs/arm64-v8a/libp7zbin.so`:

```powershell
pwsh -File tools/build-7zip-android.ps1 -Abi arm64-v8a -SrcDir <7zip-src> -Verify
```

- Parses 7-Zip's own makefiles to get the exact translation-unit list, so it stays faithful to the
  official build without needing GNU make.
- Resolves the NDK from either a versioned directory or the `ndk/` parent (highest installed wins).
- Static libc++/libc++abi, `max-page-size=16384` (required on Android 15+), no `libc++_shared.so`.
- The result is a PIE **executable** renamed to `lib*.so` so it lands in the app's native library
  directory — the only location Android still allows executing from.

`archive/Native7z` copies nothing: it executes `nativeLibraryDir/libp7zbin.so` directly
(Android 10+ denies `execute` on app data files), passes `-w <filesDir>/tmp` because 7-Zip's POSIX
build defaults to an unwritable `/tmp`, and always passes `-p` so it never blocks on a password prompt.

---

## Layout

```
app/src/main/java/com/zfile/app/
├── App.java                  application, theme/locale, insets helper, diagnostic log
├── Prefs.java                preferences
├── MainActivity.java         browser, selection, file ops, compress dialog
├── SearchActivity.java       three search engines, streamed results
├── TextActivity.java         text/script/code editor
├── TextEditor.java           text-file detection and routing
├── ArchiveActivity.java      archive preview, selective extraction, nested archives
├── SettingsActivity.java     theme / language / privilege / appearance / index
├── AboutActivity.java        version + third-party notices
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
│   └── CommonExt.java        "interesting extension" whitelist
├── install/ApkInstaller.java apk / apks / xapk install paths
├── media/Thumbs.java         image, video and APK-icon thumbnails
├── fs/Fs.java                sandbox ↔ privileged-shell routing
└── shell/
    ├── Shell.java            backend contract
    ├── SuShell.java          su backend
    ├── ShizukuShell.java     official Shizuku SDK backend
    ├── ShizukuBinderState.java
    └── Privilege.java        single entry point, always off the main thread
```

Diagnostics go to `Android/data/com.zfile.app/files/zfile-diag.log` (rotated at 512 KB): app start,
native engine probe, privilege probes, index runs and their durations, index searches with the path
they took. Successful `find` calls during indexing are not logged, so the file stays small.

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
- Very large directories: recycled-view fine tuning
- Writing rar is out of scope (unRAR restriction)

## License

MIT for this project's own code. The bundled 7-Zip binary keeps its upstream license.
