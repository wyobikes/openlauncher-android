# Open Launcher for Android

This is an EXPERIMENTAL launcher. The state of Proton translation to ARM Android devices is still in early development. DroidDeck probably has a more stable platform for this in general, but Open Launcher is meant to avoid needing to sign into Steam and be used standalone to organize non-Steam games easily. There is more detail below, but I am only testing and developing this project for my tablet which has a Snapdragon 8 Elite Gen 5 processor. Hopefully it goes without saying that translating a Windows game built for Windows and x86-64 to ARM and Android will have performance drawbacks. This project is YMMV, and will receive more active development once the landscape is more clear and realized for Proton game translation on Android tablets/phones. It still is not clear what games will even run well on high end Android devices, though it looks like some people have been playing Cyberpunk for example on low settings. 

There are no plans to build an iOS version of this app as it would need to go through more extensive and invasive approval to be added to the iOS store. 

The Android edition of [Open Launcher](https://github.com/wyobikes/openlauncher): a game launcher that runs Windows games through Proton without Steam, downloads fast, and has a real browser built in. Same product, same look, built for phones and Android gaming handhelds with controller navigation.

This edition is young. The browser and the downloader work, downloaded games are unpacked and added to the library, and games start: the first one has been played on a real device, with touch, a controller and sound. That is one game on one tablet so far, so expect rough edges on anything else (see [Where this is going](#where-this-is-going)).

## What it does today

- **Library.** Keeps your list of games with the desktop launcher's card grid. **+ Add game** lists the folders in the games folder that are not in the library yet, finds the `.exe` files inside and suggests the likeliest one, the same way the desktop launcher does. Tap a game and it is looked up in the Steam store by name ("Is this game Hades?"); say yes, or search for the right one, and the card takes the official name and cover. Only the store's public pages are used: no Steam account and no Steam client.
- **Browser.** The system WebView with Brave's ad-block engine running the uBlock Origin filter lists (EasyList, EasyPrivacy and uBlock's own) plus large domain lists. Pop-ups are refused, and a page cannot send you to another site by itself, or to a site on the ad list, without asking you first. Tap a download link and the file goes to the downloader with the page's cookies and referrer, so links behind a login work.
- **Downloads.** A queue that survives the app being closed, resumes interrupted files, retries on bad connections, and shows progress in a notification. Paste a link, start one from the browser, or share a link to Open Launcher from another app.
- **Extraction.** A finished zip, 7z or RAR is unpacked into its own folder in the games folder and offered with **Add to library**. Multi-part archives (`.part1.rar`, `.7z.001`, `.r00`) wait until you have every part and press **Extract** on any of them. The archive is deleted once it has been unpacked without error, since a phone rarely has room for a game twice; if unpacking fails it is kept and can be tried again. Password-protected archives cannot be opened yet.
- **The desktop launcher's look.** The same colours, the same Noto Sans and Noto Sans Mono faces, the same sidebar, cards and spacing. On a wide screen (a handheld in landscape, a tablet) the sidebar is always there; on a phone it slides in from the edge. Every control shows an accent-coloured ring when a controller or keyboard focuses it.

- **Playing games.** The Proton page downloads and unpacks the game runtime once: Proton 11 for 64-bit ARM and the small Linux system it runs in, about 310 MB to download and about 1.7 GB once unpacked (see [How much space it takes](#how-much-space-it-takes)), each file checked against a pinned checksum. After that, **Play** in a game's dialog starts the game on its own full-screen page:
  - The picture is sized to the shape of your screen. A tap is a click where you touch, and a connected controller is passed to the game as an Xbox-style pad.
  - Back opens a menu to quit the game or show its log. If a game fails to start or ends badly, the log is shown instead, with the end of the game's own log file added, and can be copied.
  - Leaving the app freezes the game so it does not run unseen. Coming back asks whether to continue playing or quit it.
  - When the game closes, you are back in the library.
- **Knowing what a game needs.** Before a game is ever started, its dialog says what kind of program it is (32 or 64-bit, its engine, which version of Direct3D it uses) and warns about anything known not to work here, such as an anti-cheat system. Direct3D 8 to 12, OpenGL and Vulkan games are provided for. Games written for .NET Framework (XNA and FNA among them) need Mono, an optional 40 MB install on the Proton page. Common cases are handled without being asked: a mod loader in the game's folder is loaded, and Chromium-based games are started without their sandbox.
- **A choice of GPU driver, per game.** On Adreno GPUs games start on Turnip, the open-source driver that other Windows-on-Android launchers use too; the device's own driver is the other choice, and the only one on other GPUs. The Turnip packed into the app is the DroidDeck project's build.
- **Per game.** Steam-style launch options (`DXVK_HUD=fps %command% -windowed`), and **Remove**, which can also delete the game's files and its saves.

Devices (Syncthing pairing and save sync) has its page and headings in place and says plainly that it is not here yet.

## What it runs on

Android 9 or later, 64-bit ARM. Playing games needs a Qualcomm Snapdragon with a recent Adreno GPU, the same as every Windows-on-Android project. It has been tried on one device, a tablet with a Snapdragon 8 Elite Gen 5 (Adreno 840) on Android 16; older chips and other makes of GPU are untested. Without the runtime, the browser, downloader and library run on any 64-bit ARM device, and an x86_64 build exists for the emulator.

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

Games come on top of this: each game's own files, plus a Windows folder (a Wine prefix) for each game, which holds its settings and saves. Games are kept in the app's private storage, because Android cannot serve a game to Wine from shared storage: on the test tablet, trying to crashed Android's own storage service. A game copied over USB into the app's `games` folder is moved inside when the app starts.

The app targets Android 9 (API 28) on purpose. From Android 10, an app that targets a newer release may not run programs stored in its own data folder, and running Proton, Wine and the games themselves is the whole point. Winlator and its forks make the same choice.

## Where this is going

Games start and can be played. What is left, roughly in order:

1. **Make it dependable.** Two games on one device prove the path, not the product: one 64-bit and one 32-bit, both Direct3D 11. More games and more devices need trying; Direct3D 12 and .NET games are provided for but have not been run on a device. Turnip became the usual GPU driver after the 32-bit game lost its graphics device on the tablet's own driver and ran on Turnip, but that is one tablet's word.
2. **Per-game settings.** Screen size, GPU driver, the DirectX layer and the x86 translator's speed-against-accuracy presets are all fixed choices today. The engine has every one of them as a setting; none has a screen here.
3. **Playing without a controller.** On-screen buttons and sticks for games that need a keyboard or mouse buttons. A tap is only a left click for now.
4. **Staying alive in the background.** A paused game is not protected: Android may close it if you stay away long enough. A notification that holds it, with Continue and Quit on it, would fix that.
5. **Building the engine's native code from source.** Several of its libraries are fetched prebuilt from GameNative (see [Building it yourself](#building-it-yourself)), and the source of some is not in GameNative's repository. That has to be settled before a build of this app is handed to anyone else.
6. **Steam-free extras from the desktop editions.** Debrid accounts for the downloader, Devices (moving games between your own machines), and save-game sync.
7. **Signed releases.** Only debug builds exist so far.


## Building it yourself

You need a JDK (17 or newer), the Android SDK with the NDK version named in `app/build.gradle.kts`, CMake and make, and Rust with the Android targets:

```bash
rustup target add aarch64-linux-android x86_64-linux-android
```

Three parts are native code built from source: the ad-block engine (Rust), libarchive with liblzma and Zstandard (C), and a small path redirector the game runtime is started with (C, `native/redirect-shim/`). The build downloads one pinned release each of libarchive, XZ Utils and Zstandard and checks each one's SHA-256 before using it.

The game engine is different: its own native libraries, and the DXVK, FEX and graphics archives it unpacks into a game's Windows folder, are fetched prebuilt from a pinned commit of GameNative's repository, each checked against a SHA-256 in `engine/build.gradle.kts`. None of them is stored in this repository. `engine/README.md` lists them and says where the engine's code came from.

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
  - `library/` — the game list, archive extraction, the executable finder, Steam matching, launch options, where games are kept, and encrypted secret storage.
  - `runtime/` — downloading and checking the game runtime's files.
  - `diagnostics/` — the on-device log.
- `engine/` — the game engine, in its own module: GameNative's Winlator-based engine kept as upstream wrote it, plus this launcher's own code for installing the runtime and starting a game. See `engine/README.md`.
- `native/adblock-bridge/` — the Rust bridge to Brave's ad-block engine.
- `native/archive-bridge/` — the C bridge to libarchive.
- `native/redirect-shim/` — the path redirector loaded into every runtime program, so that a root filesystem built for another app's install path works under this one.
- `scripts/env.sh` — toolchain paths for building.

The browser, downloader and archive code began life in [Open Reader](https://github.com/wyobikes/openreader), the same author's comic and book reader, where they have been in daily use.

## Licence

Open Launcher is free software under the [GNU General Public License v3.0 or later](LICENSE).

It builds on other people's work: the game engine from GameNative (GPL 3.0), itself built on Winlator (LGPL 2.1 and MIT); DD-Turnip, the DroidDeck project's build of Mesa's Turnip driver (Mesa is MIT, their patch set GPL 3.0; the source of each build is published with it), fetched prebuilt; Proton, as built for Android by GameNative from Valve's sources, with Wine (LGPL 2.1), FEX (MIT) and DXVK (zlib), and PulseAudio (LGPL 2.1), all downloaded or fetched prebuilt rather than built here; Timber and Apache Commons Compress (Apache 2.0), zstd-jni (BSD 2-clause) and XZ for Java (0BSD); AndroidX and Jetpack Compose, OkHttp and kotlinx.serialization (Apache 2.0); adblock-rust by Brave (MPL 2.0), built from source; libarchive (BSD 2-clause), liblzma from XZ Utils (0BSD) and Zstandard (BSD 3-clause), built from source; the EasyList and EasyPrivacy lists (GPL 3.0 or CC BY-SA 3.0), uBlock Origin's filter lists (GPL 3.0), Steven Black's hosts list (MIT) and the HaGeZi lists (GPL 3.0), downloaded at run time; and the Noto Sans and Noto Sans Mono fonts (licence in `licenses/`).
