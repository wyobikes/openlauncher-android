# Open Launcher for Android

The Android edition of [Open Launcher](https://github.com/wyobikes/openlauncher): a game launcher that runs Windows games through Proton without Steam, downloads fast, and has a real browser built in. Same product, same look, built for phones and Android gaming handhelds with controller navigation.

This edition is at the very start. The browser and the downloader work, and downloaded games are unpacked and added to the library. Launching games is being brought up and is not reliable yet: the game runtime is the next piece, and it is a large one (see [Where this is going](#where-this-is-going)).

## What it does today

- **Library.** Keeps your list of games with the desktop launcher's card grid. **+ Add game** lists the folders in the games folder that are not in the library yet, finds the `.exe` files inside and suggests the likeliest one, the same way the desktop launcher does. Tap a game and it is looked up in the Steam store by name ("Is this game Hades?"); say yes, or search for the right one, and the card takes the official name and cover. Only the store's public pages are used: no Steam account and no Steam client.
- **Browser.** The system WebView with Brave's ad-block engine running the uBlock Origin filter lists (EasyList, EasyPrivacy and uBlock's own) plus large domain lists. Pop-ups are refused, and a page cannot send you to another site by itself, or to a site on the ad list, without asking you first. Tap a download link and the file goes to the downloader with the page's cookies and referrer, so links behind a login work.
- **Downloads.** A queue that survives the app being closed, resumes interrupted files, retries on bad connections, and shows progress in a notification. Paste a link, start one from the browser, or share a link to Open Launcher from another app.
- **Extraction.** A finished zip, 7z or RAR is unpacked into its own folder in the games folder and offered with **Add to library**. Multi-part archives (`.part1.rar`, `.7z.001`, `.r00`) wait until you have every part and press **Extract** on any of them. The archive is deleted once it has been unpacked without error, since a phone rarely has room for a game twice; if unpacking fails it is kept and can be tried again. Password-protected archives cannot be opened yet.
- **The desktop launcher's look.** The same colours, the same Noto Sans and Noto Sans Mono faces, the same sidebar, cards and spacing. On a wide screen (a handheld in landscape, a tablet) the sidebar is always there; on a phone it slides in from the edge. Every control shows an accent-coloured ring when a controller or keyboard focuses it.

- **The game runtime, installable.** The Proton page downloads and unpacks Proton 11 for 64-bit ARM and the small Linux system it runs in: about 310 MB to download and about 1.7 GB once unpacked (see [How much space it takes](#how-much-space-it-takes)). Each file is checked against a pinned checksum. A game's dialog also holds its Steam-style launch options and **Remove**, which can delete the game's files and its saves as well. Once the runtime is installed, **Play** in the dialog starts the game on its own full-screen page, with a log to copy if it fails. It has started its first game on one device (a Snapdragon 8 Elite Gen 5 tablet on Android 16); other devices and games are untried.

Devices (Syncthing pairing and save sync) and per-game settings have their pages and headings in place, and say plainly that they are not here yet.

## What it runs on

Android 9 or later, 64-bit ARM. The game runtime will need a Qualcomm Snapdragon with an Adreno 7xx or newer GPU, the same as every Windows-on-Android project; until then the app itself runs on any 64-bit ARM device, and an x86_64 build exists for the emulator.

## How much space it takes

About **1.8 GB** on the device with the game runtime installed, before any games:

| Part | Size |
| --- | --- |
| The app itself | about 90 MB |
| Proton 11.0-3, unpacked | about 800 MB |
| The Linux root filesystem, unpacked | about 860 MB |
| The Windows-folder template, kept for setting up each game | 40 MB |

Installing the runtime downloads about 310 MB (Proton 94 MB, the root filesystem 175 MB, the template 40 MB). The first two are deleted once unpacked, but they sit beside the unpacked files while that happens, so the Proton page asks for about 2.3 GB free before it starts.

Without the runtime the app takes about 90 MB, and the browser, downloader and library work as they are.

Games come on top of this: each game's own files, kept in the app's private storage because Android cannot serve a game to Wine from shared storage, plus a Windows folder (a Wine prefix) for each game. How large that folder is has not been measured yet, because games cannot be started yet.

The app targets Android 9 (API 28) on purpose. From Android 10, an app that targets a newer release may not run programs stored in its own data folder, and running Proton, Wine and the games themselves is the whole point. Winlator and its forks make the same choice.

## Where this is going

The plan, in order:

1. **The game runtime.** Proton built for 64-bit ARM with FEX translating x86 code, as Valve does for the Steam Frame, downloaded from GitHub releases the way the desktop edition fetches GE-Proton, with no Steam client involved. Around it, the pieces every Windows-on-Android launcher needs: an in-process display server drawing into the app's window, Turnip for Adreno Vulkan, audio and input mapping. This code is being brought in as its own Gradle module so the launcher stays separate from it.
2. **Debrid**, **Devices** and **Saves**, matching the desktop editions.

## Building it yourself

You need a JDK (17 or newer), the Android SDK with the NDK version named in `app/build.gradle.kts`, CMake and make, and Rust with the Android targets:

```bash
rustup target add aarch64-linux-android x86_64-linux-android
```

Two parts are native code built from source: the ad-block engine (Rust) and libarchive with liblzma and Zstandard (C). The build downloads one pinned release each of libarchive, XZ Utils and Zstandard and checks each one's SHA-256 before using it.

Point the build at your toolchain, then build:

```bash
source scripts/env.sh
```

```bash
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. The default build is 64-bit ARM only. `-Pabi=x86_64` builds one for the emulator, and a comma-separated list puts several in one larger APK.

Run the unit tests with `./gradlew testDebugUnitTest`.

## Project layout

- `app/src/main/kotlin/xyz/dnadve/openlauncher/`
  - `ui/` — the screens and the theme (`ui/theme/` holds the desktop palette, type and shapes).
  - `browser/` — the WebView engine, ad blocking and the navigation guard.
  - `download/` — the downloader, the queue and the worker.
  - `library/` — the game list, archive extraction, the executable finder and encrypted secret storage.
  - `diagnostics/` — the on-device log.
- `engine/` — the game engine, in its own module: GameNative's Winlator-based engine, not yet able to run a game. See `engine/README.md`.
- `native/adblock-bridge/` — the Rust bridge to Brave's ad-block engine.
- `native/archive-bridge/` — the C bridge to libarchive.
- `scripts/env.sh` — toolchain paths for building.

The browser, downloader and archive code began life in [Open Reader](https://github.com/wyobikes/openreader), the same author's comic and book reader, where they have been in daily use.

## Licence

Open Launcher is free software under the [GNU General Public License v3.0 or later](LICENSE).

It builds on other people's work: the game engine from GameNative (GPL 3.0), itself built on Winlator (LGPL 2.1 and MIT); AndroidX and Jetpack Compose, OkHttp and kotlinx.serialization (Apache 2.0); adblock-rust by Brave (MPL 2.0), built from source; libarchive (BSD 2-clause), liblzma from XZ Utils (0BSD) and Zstandard (BSD 3-clause), built from source; the EasyList and EasyPrivacy lists (GPL 3.0 or CC BY-SA 3.0), uBlock Origin's filter lists (GPL 3.0), Steven Black's hosts list (MIT) and the HaGeZi lists (GPL 3.0), downloaded at run time; and the Noto Sans and Noto Sans Mono fonts (licence in `licenses/`).
