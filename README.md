<p align="center">
  <img src="docs/icon_512.png" width="144" alt="Project Peninsula Icon" />
</p>

<h1 align="center">Project Peninsula</h1>

<p align="center">
  Native Android ARM64 port &amp; runtime for <strong>The Forest</strong> (Unity 5.6.5p4 · Win64 · Direct3D 11) — Clean-Room Lazy JIT &amp; Static AOT.<br>
  Based on <a href="https://github.com/zwaetschge"><strong>zwaetschge</strong></a>'s original upstream port. Modified and Enhanced by <a href="https://youtube.com/@xhyn_ph"><strong>XHYN_PH</strong></a>.
</p>

<p align="center">
  <a href="https://github.com/zwaetschge">Original Author (zwaetschge)</a> ·
  <a href="https://github.com/XHYN-PH/project-raccoon">Resident Evil 2 (Project Raccoon)</a> ·
  <a href="https://github.com/XHYN-PH/project-biohazard">Resident Evil 7 (Project Biohazard)</a> ·
  <a href="https://youtube.com/@xhyn_ph">YouTube</a> ·
  <a href="https://t.me/xhynports">Telegram</a>
</p>

> **Upstream Credit:** Virtually all of the foundational engineering behind this runtime — the Win64 static/Cranelift Lazy JIT runtime, native Unity Mono 4.8 ARM64 bridge, DXVK-Native Android patches, multi-client WASAPI audio mixer, and Android launcher — is the original work of **[zwaetschge](https://github.com/zwaetschge)**.

### What's New in Project Peninsula (`v0.2.5`)

- **Switchable DXVK Backends (`1.9.2 Stable` ↔ `2.6.9-gplall`)**: 16-KiB aligned `dlopen` plugins with isolated `dxvk269_cache/`, persistent `VkPipelineCache`, allocator thread-safety fix, and Android `VK_SUBOPTIMAL_KHR` swapchain fix.
- **Async Shaders & Launcher Tuning**: Selectable Async mode (`On (GPL+Async)` / `Async Only` / `Off`), `dxvk.numCompilerThreads`, `48 FPS` cap (`48/96/144 Hz` panel matching), Frame Queue (`1 / 2 / 3`), TBDR Safe Mode, VRAM Budget (`Auto / 2–6 GB`), and 1-tap Shader Cache clearing.
- **Zero-Copy HLE & COM Fast Paths + ADPF + Heap Hygiene**: Direct `SeCpu` HLE & DXVK COM fast paths, Android `APerformanceHintManager` (ADPF) frame-time reporting, and `mallopt(M_PURGE, 0)` purging.
- **Dual Gamepad + Phone Haptic Rumble**: Drives both physical controllers (`SDL_RumbleGamepad`) and phone haptics (`Vibrator` / `VibrationEffect`) from `XInputSetState`.
- **Upgraded Touch & Mouse Controls**: Dual-stick (`L` + `R`) + D-Pad overlay, non-focus-stealing **`⚙` Quick Settings Drawer** (drag-to-customize layout, opacity, scale, mouse/look sensitivity, live FPS + DXVK pill), and **Android Pointer Capture** for hardware mice.

A native Android (`arm64-v8a`) port of the PC version of **The Forest** (Unity 5.6.5p4, Win64, Direct3D 11, FMOD Studio), available in **two modes** sharing the same native Android runtime (**Unity Mono 4.8** ARM64 Boehm GC, switchable **DXVK Native `1.9.2b` / `2.6.9-gplall`** D3D11 → Vulkan, and native multi-client **WASAPI → SDL3/AAudio** audio mixer — no Wine, no Box64):

1. **Clean-Room On-Device Lazy JIT (`v0.2.5`, Prebuilt APK available — Bring Your Own PC Files):** Embeds a clean-room Rust/Cranelift x86-64 → ARM64 JIT compiler (`jit/` → `libtfjit.a`) that compiles `TheForest.exe` and its four native Win64 plugins (`fmod.dll`, `fmodstudio.dll`, `CSteamworks.dll`, `UnityImageNativePlugin.dll`) directly on your Android device on demand and caches the compiled ARM64 code on disk (`jit_cache/`). The Lazy JIT APK contains **zero game code, zero lifted functions, and zero game assets** — just install it and import your own PC copy of *The Forest*.
2. **Static AOT Recompilation (Build It Yourself):** Translates all **246,400 functions** across **619 C units** ahead-of-time to C and compiles them natively with Clang `-O2 -march=armv8.2-a` for maximum peak frame rate. Because a statically recompiled APK contains code lifted from your local PC binaries, no static AOT APK is distributed — build it locally for personal use only via `./build.sh "/path/to/The Forest"`.

**No game files are distributed here.** You must supply your own legally purchased PC copy of *The Forest* (`TheForest.exe` + `TheForest_Data/`). *The Forest* is © Endnight Games Ltd.; this project is unaffiliated with Endnight Games.

*Deutsche Version: [README.de.md](README.de.md)*

## Screenshots

<table>
  <tr>
    <td width="50%"><img src="docs/shot_title_odin3.jpg" alt="3D Cave Title Screen on AYN Odin 3 at 60 fps"><br><sub>3D Cave Title Screen on AYN Odin 3 (1280×720), locked 60 fps</sub></td>
    <td width="50%"><img src="docs/shot_crash_odin3.jpg" alt="Waking up in the crashed plane fuselage on AYN Odin 3"><br><sub>Waking up inside the crashed fuselage with PadView overlay</sub></td>
  </tr>
  <tr>
    <td colspan="2" align="center"><img src="docs/shot_gameplay_odin3.jpg" width="75%" alt="Outdoor 3D Forest gameplay on AYN Odin 3"><br><sub>Outdoor 3D Forest gameplay on AYN Odin 3 (1280×720): sunlit pines, plane axe, HUD, FMOD audio</sub></td>
  </tr>
</table>

## Status

Playable singleplayer (`0.2.4`). Verified on real Android hardware (**AYN Odin 3**, **Samsung Galaxy Tab S8 Ultra**, and **Alldocube iPlay 60 Mini Turbo**): boot, 3D cave title screen, full controller-only NGUI menu navigation (`A`/`B`/`Y`/`Start`, sticks, D-Pad), new game creation, `ForestMain_v08` open-world loading (`0` Mono/Astar/ItemDatabase exceptions), plane crash intro & skip, outdoor 3D Forest exploration, glitch-free FMOD Studio WASAPI → SDL3/AAudio stereo audio, direct Android physical gamepad driver + auto-hiding toggleable on-screen `PadView`, automatic English/German launcher localization, automatic ZIP64 data-pack unpacking, automatic first-run crisp mobile graphics preset (`FullRes` textures + `FXAA`), and persistent on-device Lazy JIT code cache (`tfjit-v2-aarch64-*.bin`) + Adreno `VkPipelineCache`. Technical log: [`port/RECOMP_STATUS.md`](port/RECOMP_STATUS.md).

| Device | Mode | GPU | Resolution | Title Screen | Open-World Forest | Memory (PSS) |
|---|---|---|---|---|---|---|
| Samsung Galaxy Tab S8 Ultra (Snapdragon 8 Gen 1) | Static AOT (`0.2.0`) | Adreno 730 | 1280×800 | **60.4 fps** (`p50 = 16.5–16.7 ms`) | **30.9–34.2 fps** (`p50 = 27.5–32.6 ms`) | `2.98 GB` in-game |
| AYN Odin 3 (Android 15, Snapdragon 8 Elite) | Static AOT (`0.1.0`) | Adreno 830 | 1280×720 | **59.7–60.3 fps** (`p50 = 16.5–16.8 ms`) | `0.1.0`: `14.1–16.3 fps`; `0.2.x` targets **~50–60 fps** | `1.11 GB` title / `2.07 GB` in-game |
| Alldocube iPlay 60 Mini Turbo (Snapdragon 6 Gen 1) | **Clean-Room Lazy JIT (`0.2.4`)** | Adreno 710 | 1280×800 | **23.7 fps** (`29,305` cached funcs, `32.7 MB` cache) | **16.0–16.8 fps** (crashed plane & 3D forest, `0` exceptions) | ~2.1 GB |

Requirements: `arm64-v8a` Android 10+ (API 29+), Vulkan 1.1, **≥ 6 GB RAM**, ~2.2 GB free storage for game data and shader/JIT caches. Verified on Qualcomm Adreno 710, Adreno 730, and Adreno 830; Mali and Xclipse GPUs are untested.

## Build Requirements

- Your own PC installation of **The Forest** (Win64, Unity `5.6.5p4`) with these exact 5 PE binaries:
  - `TheForest.exe` — SHA-256 `2e93a06b8bd865d5aa0ee7257adc7cdfd3d3b8bd182584ef77d7df6bb936c943`
  - `TheForest_Data/Plugins/fmod.dll` — SHA-256 `76157845d72b2144c755f66c9359ba24a2f173e1518afac0d058626f70b6ec9a`
  - `TheForest_Data/Plugins/fmodstudio.dll` — SHA-256 `cf9bbdebab60ec6212d2222788c95e326d901c6dc47b106c4e63c5f9261ad3e5`
  - `TheForest_Data/Plugins/CSteamworks.dll` — SHA-256 `014b8d88f40584ec724c06abcdefcc40e81a4246da692a3468d7b6b6f243fc8f`
  - `TheForest_Data/Plugins/UnityImageNativePlugin.dll` — SHA-256 `061ba680e7c3e63fd9bf077e3e76c207dc3a8fb22b2365dcd3472bc67c52f051`
  *(Other versions will likely fail hash verification; set `FORCE=1` only if you intend to adapt lift settings.)*
- **Docker** (Linux, macOS, or Windows with WSL2), **≥ 16 GB RAM**, **~30 GB free disk space**, and internet access (Android SDK/NDK and pinned third-party sources are fetched during the build).

## Build

### Option A: Clean-Room Lazy JIT APK (No Game Files Needed to Build)

Download the prebuilt `TheForest-Android-Lazy-0.2.4.apk` from [GitHub Releases](https://github.com/zwaetschge/theforest-android/releases), or build it yourself with zero game files required:

```sh
git clone https://github.com/zwaetschge/theforest-android.git
cd theforest-android
./build.sh --lazy
```

Output: `out/TheForest-Android-Lazy-0.2.4.apk` (~9.4 MB, 100% clean-room).

### Option B: Static AOT Recompilation APK (Build From Your Own PC Copy)

```sh
git clone https://github.com/zwaetschge/theforest-android.git
cd theforest-android
./build.sh "/path/to/The Forest"
```

Output: `out/TheForest-Android-0.2.4.apk` (~64 MB, personal use only).

What `./build.sh` does (inside Docker via `docker/Dockerfile` and `tools/build.sh`):

1. Verifies the SHA-256 hashes of all five Win64 PE modules from your PC copy.
2. Fetches pinned third-party sources (`tools/fetch_deps.sh`): `pcrecomp` (+ `tools/patches/pcrecomp-theforest.patch`), `dxvk-native` `native-1.9.2b`, `Unity-Technologies/mono` `unity-5.6-mbe` (+ `tools/patches/mono-unity56-android.patch`), and `SDL 3.2.12`.
3. Rebases the five PE modules to fixed virtual addresses (`tools/rebase.py`), catalogs `.pdata`, lifts all 246,400 x86-64 functions into 619 C files under `gen/` (kept local), and applies native ARM64 NEON / intrinsic hot-path patches (`tools/patch_gen.py`).
4. Prepares DXVK Native D3D11 for Android (`gfx/dxvk/prepare.py`) and compiles its built-in Vulkan 1.1 shaders (`gfx/dxvk/shaders.py`).
5. Cross-compiles Unity Mono 4.8 (Boehm GC) for `arm64-v8a` (`tools/build_mono_android.sh`) and builds the 13 open-source Mono 4.8 BCL DLLs (`tools/build_mono_bcl.sh`) bundled in `assets/mono_bcl/`.
6. Compiles `libmain.so` (**614.5/619 units = 99.3%** at `-O2 -march=armv8.2-a`, only 4.5 units at `-O0` per `config/o0_host.txt` + `0018` cold-tail pragma) + `libSDL3.so` for `arm64-v8a` using Android NDK `27.3.13750724`.
7. Builds and signs `out/TheForest-Android-0.2.3.apk` with Gradle (auto-generates a reusable keystore in `work/release.keystore`, or uses `TF_KEYSTORE*`).

Low on RAM? Pass `JOBS=4 ./build.sh ...` to cap parallel compilation jobs. On Linux without Docker, install the packages from `docker/Dockerfile` and run `sh tools/build.sh "/path/to/The Forest"` directly.

## Install & Play

1. Install the APK: `adb install -r out/TheForest-Android-Lazy-0.2.4.apk` (or your locally built `out/TheForest-Android-0.2.4.apk`).
2. Import your PC game data (~1.99 GB: `TheForest.exe` and `TheForest_Data/`):
   - Open the app and tap **"Select Folder" / „Ordner wählen“** to pick your game folder via Android SAF, **or**
   - pack your game folder into a ZIP/ZIP64 archive and pick it via **"Select Data Pack (ZIP)" / „Datenpaket (ZIP) wählen“** (or drop it into `Android/obb/ch.plum.theforest/` for automatic unpacking on next launch), **or**
   - copy via USB/ADB into `Android/data/ch.plum.theforest/files/game/`.
3. Tap **"Play" / „Spielen“**. *(On Lazy JIT first launch, functions are compiled on demand and cached in `jit_cache/`; subsequent launches reload them instantly.)*

### Controls & Options

- **Physical Controller** (built-in handheld controls, Bluetooth, USB): direct Android hardware gamepad driver mapped to XInput slot 0 + virtual XInput HID device for Unity 5.6 NGUI menus (`A`/`B`/`Y`/`Start`, sticks, D-Pad, triggers); auto-hides the on-screen pad when detected.
- **On-Screen Pad (`PadView`)**: left stick, `A`/`B`/`X`/`Y`, `LB`/`RB`/`LT`/`RT`, `LS`/`RS`, `Back`/`Start`, right-half swipe for camera look, short tap for menu clicks, and **`Pad` / `Pad ✕`** in the top-right corner to toggle visibility.
- **Resolution**: defaults to 1280 px width (`1280×720`, hardware-scaled by Android) for best performance; optional **"Volle Bildschirmauflösung"** toggle in the launcher.
- **Graphics Preset**: on first launch (or one-time upgrade from `0.1.0`), applies a crisp mobile graphics preset (`FullRes` textures + `FXAA` + mobile-tuned shadows/physics) for 30–60 fps; all settings remain freely adjustable in-game under `OPTIONS → GRAPHICS`, and the launcher includes a one-tap reset button.
- **Saves, Config & Caches**: stored under `Android/data/ch.plum.theforest/files/user/` (`registry.dat`, `C/Users/Player/...`, `jit_cache/tfjit-v2-aarch64-*.bin`, `vk_pipeline.cache`, `app_process64.dxvk-cache`, `runtime.log`).

## Known Limitations

- **Multiplayer / Steamworks:** Offline-stubbed (`runtime/src/steam.c`); singleplayer modes run fully offline.
- **GPU Support:** Verified on Qualcomm Adreno 710, Adreno 730, and Adreno 830; Mali and Xclipse GPUs are untested.

## License

Original code in this repository is licensed under the **MIT License** ([`LICENSE`](LICENSE)). Third-party open-source components fetched during the build are listed in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md). **The Forest**, its code, and its assets are not included in this repository and remain the property of Endnight Games Ltd.
