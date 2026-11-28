# Open Launcher for Android

Kotlin + Jetpack Compose. Package `xyz.dnadve.openlauncher`. GPL-3.0-or-later.
Sibling of the desktop launcher at `~/protonlauncher/tauri-launcher` (Rust + React, Tauri and Electron editions). Nothing is shared at the code level; the desktop app is the design reference.

## Build and test

```bash
source scripts/env.sh          # JDK 21 and Android SDK under ~/Android; see the file
./gradlew assembleDebug        # app/build/outputs/apk/debug/openlauncher-debug.apk
./gradlew testDebugUnitTest    # builds the native bridges for this computer first
./gradlew lintDebug
```

- Default ABI is `arm64-v8a`. `-Pabi=x86_64` for an emulator; comma-separated list for several.
- No emulator or device is set up on this machine. Install on a phone with `adb install -r`.
- `builds/` and `*.apk` are ignored by git. Release signing reads `keystore.properties` (ignored) if present.

## Rules that are easy to break

- **targetSdk stays 28.** Android 10+ forbids apps targeting newer SDKs from executing programs in their own storage; the game runtime (Proton, Wine, games) needs exactly that. Lint ignores for this are in `app/lint.xml`. Do not "modernise" it.
- **JNI symbol names must match the package.** Native entry points are `Java_xyz_dnadve_openlauncher_<pkg>_<Class>_<method>` in `native/adblock-bridge/src/lib.rs` and `native/archive-bridge/archive_bridge.c`. Code copied from Open Reader (`~/openreader`, package `dev.local.androidreader`) must be renamed in both the Kotlin and the native side; the unit tests catch it.
- **Keep the desktop's look.** Colours only from `Palette` (`ui/theme/Color.kt`, copied from the desktop `src/App.css`), fonts from `ui/theme/Type.kt` (bundled Noto Sans / Noto Sans Mono), building blocks from `ui/Widgets.kt` (`Page`, `PageHead`, `Card`, `Notice`, `Empty`, `Tag`, `Code`, `Muted`). Dark only. New screens mirror their desktop page's headings and copy where one exists (`~/protonlauncher/tauri-launcher/src/pages/*.tsx`).
- **Controllers.** Every clickable gets `Modifier.focusRing(shape)` so D-pad focus is visible. Keep the sidebar (`ui/LauncherShell.kt`) as the one navigation structure: always visible at ≥720dp, a drawer below.
- **Games live in private storage** (`filesDir/games`), never under `/storage/emulated`: Wine reading a game through Android's shared storage crashed the system's storage service on a real device, which then killed the game. The external `games` folder is only a drop folder (`library/GameStorage.kt`). Keep Wine's drives private too.
- **No Steam.** The runtime must launch Windows executables through Proton without the Steam client. See HANDOFF.md for the engine plan.
- Comments and docs are written for a person, in plain English, as in Open Reader. Commit messages explain the why.

## Layout

- `app/src/main/kotlin/xyz/dnadve/openlauncher/` — `ui/` screens and theme; `browser/` WebView engine, ad blocking, navigation guard; `download/` downloader, queue, worker; `library/` game list (`LibraryStore`), extraction (`Archives`, `ExtractWorker`, `NativeArchive` over libarchive), `ExeScanner`, `Steam` (store search and covers, no client), `SecretBox` (keystore encryption); `diagnostics/` on-device log.
- `native/adblock-bridge/` Rust (Brave adblock crate, pinned); `native/archive-bridge/` C (libarchive, XZ Utils and Zstandard fetched and checksummed by Gradle; zip, 7z and RAR only). After changing which libraries it uses, run `./gradlew archiveBridgeAndroid archiveBridgeHost --rerun`: CMake's cache otherwise keeps the old choice.
- `engine/` the game engine as its own Gradle module: GameNative's `com.winlator` code kept as upstream wrote it, plus stand-ins under `app/gamenative/`. Read `engine/README.md` before touching it; do not reformat or "clean up" vendored files, and keep the `com.winlator` package (its native libraries depend on the name).
- `app/src/test/` unit tests; the ad-block and archive tests load host builds of the bridges.
