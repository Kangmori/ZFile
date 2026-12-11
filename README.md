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
| Views | List and grid, extension-coloured badges, sort by name / size / date (folders first), hidden files toggle |
| Bookmarks | Bottom favourites strip, plus a recent-folders list |
| Search | Recursive filename search from the current folder |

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
- Selective extraction (pick entries), extract to current folder or to a named subfolder,
  skip/overwrite policy, password prompt on demand.
- All extraction paths go through a canonical-path guard against zip-slip.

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

If your platform directory is named `android-37.0` rather than `android-37`, either create a
directory junction/symlink, or keep `compileSdk 37` and let the SDK manager resolve it.

### Native 7-Zip engine

`tools/build-7zip-android.ps1` cross-compiles the official **7-Zip 25.01** console (`7zz`) into
`app/src/main/jniLibs/arm64-v8a/libp7zbin.so`:

```powershell
pwsh -File tools/build-7zip-android.ps1 -Abi arm64-v8a -Ndk <ndk> -SrcDir <7zip-src> -Verify
```

- Parses 7-Zip's own makefiles to get the exact translation-unit list, so it stays faithful to the
  official build without needing GNU make.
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
├── App.java                  application, theme/locale, crash + diagnostic log
├── Prefs.java                preferences
├── MainActivity.java         browser, selection, file ops, compress dialog, search
├── ArchiveActivity.java      archive preview, selective extraction, nested archives
├── SettingsActivity.java     theme / language / privilege / storage access
├── AboutActivity.java        version + third-party notices
├── FileItem.java, FileAdapter.java
├── archive/
│   ├── ArchiveEngine.java    format routing, java-side readers/writers
│   └── Native7z.java         7-Zip backend (list / extract / compress)
├── fs/Fs.java                sandbox ↔ privileged-shell routing
└── shell/
    ├── Shell.java            backend contract
    ├── SuShell.java          su backend
    ├── ShizukuShell.java     official Shizuku SDK backend
    ├── ShizukuBinderState.java
    └── Privilege.java        single entry point, always off the main thread
```

Diagnostics go to `Android/data/com.zfile.app/files/zfile-diag.log` (rotated at 512 KB): uncaught
exceptions, privilege probes, every shell command and its exit code.

---

## Third-party components

| Component | License |
|---|---|
| 7-Zip (bundled as `libp7zbin.so`, built from upstream 25.01) | LGPL-2.1 + unRAR restriction |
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

- Recent-folders surfacing in the bottom strip
- Thumbnails (image / video / APK icon)
- Theme and icon-pack personalisation
- Writing rar is out of scope (unRAR restriction)

## License

MIT for this project's own code. The bundled 7-Zip binary keeps its upstream license.
