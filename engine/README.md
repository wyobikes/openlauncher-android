# The game engine

This module is the part of Open Launcher that runs Windows programs: Wine and Proton, a display server that draws into the app's window, audio, and controller and touch input. The launcher (`:app`) is the library, browser and downloader; nothing in there knows how a game is run.

**It has not run a game on a real device yet.** The runtime installs from the launcher's Proton page and a game can be started from the Library; the code follows upstream's steps but is untested outside a compiler.

## Where the code comes from

`src/main/java/com/winlator/` is the engine of [GameNative](https://github.com/utkarshdalal/GameNative) (GPL-3.0), taken at commit `7b5faaab9ff66d85f726f176cf21e34b8c085087` (28 November 2026). GameNative's engine is in turn the "Bionic" branch of [Winlator](https://github.com/brunodev85/winlator), which is why the Java package is `com.winlator`. The package name has to stay: the native libraries find their Java side by it.

The files are kept as upstream wrote them so that a later upstream version can be compared and brought in file by file. To see what has changed upstream, diff this folder against `app/src/main/java/com/winlator/` in their repository.

### What was left out

- `steampipeserver/` and `xenvironment/components/SteamClientComponent.java`: they talk to a Steam client. This launcher runs games without Steam.
- `XrActivity.java`: the VR headset build.

### What was edited

One kind of edit, in four files (`container/Container.java`, `core/DXVKHelper.java`, `core/WineUtils.java`, `xenvironment/components/BionicProgramLauncherComponent.java`): upstream writes its own install path, `/data/data/app.gamenative`, into several strings. Those now call `EngineHost.dataDir()`, which gives this app's folder. Search for `EngineHost.dataDir` to find every one.

## The stand-ins (`src/main/java/app/gamenative/`)

Upstream's engine calls into the rest of the GameNative app for things this launcher provides differently or not at all. Rather than edit the engine wherever it does, this folder has small classes with upstream's names that give the neutral answer: not signed in to Steam, gamescope not available, frame generation off, nothing to pre-compile. `Host.kt` explains the idea and holds `EngineHost`, the one place the launcher tells the engine about itself.

Six files in there are upstream's own, copied unchanged because the engine uses all of them: `data/GyroSettings.kt`, `data/ShooterModeConfig.kt`, `data/TouchGestureConfig.kt`, `events/EventDispatcher.kt`, `powercontrol/metrics/FrameTimeRing.kt` and `enums/Marker.kt`.

The module's Android namespace is `app.gamenative` for the same reason: the engine's files import `app.gamenative.R` and `app.gamenative.BuildConfig`, and this makes the build generate both. It is a Java package name only. `src/main/res/` holds just the strings, lists, layouts and images the engine refers to.

The build settings follow upstream's "legacy" flavour, the one that targets Android 9 as this app does (see `build.gradle.kts`).

## The launcher's own code in this module (`src/main/java/xyz/dnadve/openlauncher/engine/`)

`EngineRuntime` installs the runtime by driving upstream's installer classes: Proton first (a `.wcp` package handed to `ContentsManager`), then the root filesystem (`ImageFsInstaller`), then it copies the path redirector into the root filesystem. It also sets the defaults a new game container gets (Bionic, the pinned Proton, the device's own GPU driver).

## The path redirector (`native/redirect-shim/`)

The root filesystem was built for the Winlator app, so its libraries look for their data under `/data/data/com.winlator/files/imagefs`. Upstream fixes that with a library preloaded into every runtime program, `libredirect-bionic.so`, which rewrites such paths. Theirs is prebuilt, has `app.gamenative` compiled in, and its source is not published, so this project has its own: `libol_redirect.so`, which takes the real folder from the `OL_IMAGEFS` environment variable. **Whatever starts a game must set `OL_IMAGEFS` to the root filesystem's folder.** Upstream's also hooks `read`, `ioctl`, `readdir` and `fstatfs` for reasons that could not be determined; ours only rewrites paths.

## Prebuilt files fetched by the build

`build.gradle.kts` lists upstream's native libraries (`libwinlator.so`, `libwinlator_11.so`, `libxconnectorpatch.so`, `libextras.so`, `libvulkan_renderer.so`, `libevshim.so`, `libahbimage.so`) and the archives the engine unpacks at launch (graphics wrapper, DXVK, FEX, WowBox64). The build downloads each from the pinned GameNative commit and checks its SHA-256; none is kept in this repository. The source of several of these is not in GameNative's repository (`winlator/drawable.c` is in Winlator's own); building them here from source is still to do, and matters for meeting the GPL when the app is given to others.

The small text files the engine reads (`gpu_cards.json`, `common_dlls.json` and others in `src/main/assets/`) are copied in.

## The runtime downloads

Listed with their checksums in `app/.../runtime/RuntimeManifest.kt`: the root filesystem (mirrored as release `runtime-1` of this project, because upstream serves it from its own server), Proton 11.0-3 ARM64EC from GameNative's GitHub releases, and the Windows-folder template from the pinned GameNative commit. Upstream's 178 MB "patches" archive is only for its glibc containers and is not used.

## Starting a game

`GameView` is what the launcher puts on screen: it owns the display server, the renderer and the touch layer. `GameSession` does the work behind it, following the steps of upstream's `XServerScreen` that a plain X11 session with no Steam client needs:

1. Make the game's Windows folder (a "container") if it has none. Upstream's `ContainerManager.createContainer` is not used, because for this kind of container it makes a "thin" folder that needs `libgnoverlay.so` preloaded; `GameSession` makes a complete one.
2. On the first start, unpack the Windows-folder template and Proton's starter files into it and apply Wine's settings.
3. Map the game's folder as drive `A:`, install DXVK and D8VK, install the graphics wrapper, set the audio driver.
4. Start the engine's servers (shared memory, X11, PulseAudio) and then Wine: `wine explorer /desktop=shell,1280x720 winhandler.exe "A:\…\game.exe"`.

5. Watch for the game closing. Wine's desktop keeps running after the game's program exits, so the session asks Wine's helper for the list of running programs and ends when only Wine's own are left.

Choices made for a first working launch, each of which upstream offers as a setting: the Vulkan wrapper over Turnip or the device's own GPU driver (see below), PulseAudio sound (the engine's simpler ALSA path stuttered on a real device), FEX 2605 (the newest packed into the app), Wine's own Windows components, a screen of about 720 lines in the shape of the device's display, and `WINEDEBUG=err+all,fixme-all` so that failures show in the log.

## The GPU driver

A game's graphics go through the graphics wrapper to a Vulkan driver, and there are two to choose from, per game:

- **Turnip**, Mesa's open-source driver for Adreno GPUs. The default wherever it can be used (an Adreno GPU, Android 11 or newer), as a Turnip build is in GameNative and DroidDeck.
- **The device's own**, the one its maker installed. Used on every other GPU, and for any game the player switches to it.

Why Turnip is the default: on the test tablet (Adreno 840, Qualcomm's driver 842.52) a 64-bit Unity game ran the same on both, and a 32-bit Unity game drew its first screen on the device's own driver and then lost the graphics device (DXVK's `VK_ERROR_DEVICE_LOST`), leaving a black screen. On Turnip the same game reached its menu. The device's driver also fills the system log with `Unknown struct ... provided to vkQueueSubmit`, thousands of times a minute.

The Turnip packed into the app is **DD-Turnip**, the DroidDeck project's build: Mesa's development branch with their patch set, built in the open from a public recipe ([Droid-Deck/Drivers](https://github.com/Droid-Deck/Drivers), GPL-3.0) and released with a checksum and the full source of each build ([Droid-Deck/Drivers-CI](https://github.com/Droid-Deck/Drivers-CI)). GameNative's own default drivers are individuals' builds served from its server, which is why theirs were not used. Each DD-Turnip release holds an Android driver and one for DroidDeck's Linux system; `build.gradle.kts` takes the Android one, which is in the "adrenotools" form the engine's `AdrenotoolsManager` loads (`meta.json` and `libvulkan_freedreno.so`), with the `NOTICE` that says where its source is. It needs Android 11.

`EngineRuntime.installTurnip` copies it into the app's files, and `GameSession.selectGpuDriver` hands it to the wrapper through the `ADRENOTOOLS_*` variables. To move to a newer release, change the tag and checksum in `build.gradle.kts` and `EngineRuntime.TURNIP` together.

Not copied from either project, for lack of a device to try them on: DroidDeck runs Turnip with `TU_DEBUG=sysmem` by default, and GameNative adds `gmem` on Adreno 710/720/732 and `nolrz` for its "gen8" builds. A player can set `TU_DEBUG` in a game's launch options.

## Making more games work

Everything above gets one kind of game running: a 64-bit Direct3D 11 game that brings what it needs. The pieces below widen that. They came out of reading what upstream does at launch that this launcher did not; the full audit is summarised in HANDOFF.md.

- **`GameProbe`** reads a game's folder before it is started: the processor its program was built for, the graphics interfaces it links against (from the program's import tables), whether it is a .NET program, its engine, and any anti-cheat system or store launcher shipped with it. The game dialog shows this, with a plain warning for anything known not to work, and `GameSession` writes it at the top of the game's log.
- **Fixes that follow from the files.** A mod loader's `winhttp.dll`, `version.dll`, `winmm.dll`, `dinput8.dll` or `dsound.dll` in the game's folder is loaded in place of Wine's own; a Chromium-based game (Electron, NW.js) is started with `--no-sandbox`; a game that brings its own .NET runtime gets `DOTNET_EnableWriteXorExecute=0`; Fallout 3, New Vegas and Oblivion get the install path they look up in the registry. Each is said in the log when applied. Upstream has a table of fixes keyed by store id; a game here has no store id, so these are keyed by what is in the folder.
- **Direct3D 12.** vkd3d-proton is installed beside DXVK in every Windows folder. Upstream installs it only for games a store's records say need it.
- **Mono** (optional, from the Proton page): WineHQ's `wine-mono-10.4.1`, the version this Proton looks for by name, unpacked into Proton's `share/wine/mono`. That is Wine's "shared install", so nothing has to be run inside Wine to install it.

Left out on purpose: anything that removes or works around copy protection. Upstream carries Steamless, a Steam API emulator and related code; none of it is here, and `steampipeserver/` was already removed.

Checked and found unnecessary with this Proton build: upstream's Visual C++ "installed" registry marks and its rebuilt Common-Controls 6 assembly (both are already in the starter Windows folder, made by the same build), and its "Windows components" archives of Microsoft's DirectX and Visual C++ libraries (Proton ships its own versions; Microsoft's are also not ours to redistribute).

## What is still to do

1. **Try Turnip on more devices.** It is the default on the strength of one tablet (see "The GPU driver" above). Older Adreno GPUs may want the `TU_DEBUG` settings the other projects use.
2. **Per-game settings**: screen size, GPU driver, DXVK version, on-screen controls. All exist in the engine's `Container`; none has a screen here.
3. **Build the native libraries from source** (see above).

## Licences

GameNative is GPL-3.0, the same licence as this launcher. Winlator is LGPL-2.1 (the original) and MIT (the Bionic fork). The libraries this module adds: Timber, Commons Compress and the AndroidX and Material libraries (Apache 2.0), zstd-jni (BSD 2-clause) and XZ for Java (0BSD).
