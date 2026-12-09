<p align="center">
  <img src="docs/icon_512.png" width="144" alt="Project Peninsula icon" />
</p>

<h1 align="center">Project Peninsula</h1>

<p align="center"><strong>The Forest for Android</strong><br>Play the PC version on your Android device.</p>

<p align="center">
  <a href="https://github.com/XHYN-PH/project-peninsula/releases/latest"><img src="https://img.shields.io/github/v/release/XHYN-PH/project-peninsula?label=Release&amp;color=green" alt="Latest release" /></a>
  <img src="https://img.shields.io/badge/Status-In%20Development-yellow" alt="In development" />
  <img src="https://img.shields.io/badge/Android-10%2B-green" alt="Android 10 or newer" />
  <img src="https://img.shields.io/badge/Architecture-ARM64--v8a-blue" alt="ARM64 architecture" />
  <img src="https://img.shields.io/badge/Graphics-DXVK%20%2F%20Vulkan-orange" alt="DXVK / Vulkan graphics" />
</p>

<p align="center">
  <a href="https://github.com/XHYN-PH/project-peninsula/releases/latest"><strong>Download</strong></a> ·
  <a href="https://discord.gg/C6x8ZXBjvg"><strong>Discord</strong></a> ·
  <a href="https://youtube.com/@xhyn_ph"><strong>YouTube</strong></a>
</p>

---

## Overview

Project Peninsula brings the PC version of **The Forest** to Android with a launcher, touch controls and controller support. It is based on work by [zwaetschge](https://github.com/zwaetschge) and enhanced by XHYN_PH.

> [!NOTE]
> **In development:** You may encounter bugs, crashes, visual issues or incomplete features. Performance varies by device and game scene.

> [!IMPORTANT]
> The download does not include the game. You need your PC copy of **The Forest** and its files to play.

Play with **touch controls or a controller**, choose your resolution and frame rate, and adjust settings from the launcher or quick settings drawer.

## Requirements

- An **ARM64 Android device** running **Android 10 or newer**.
- Vulkan 1.1 or newer for the default renderer. Graphics-driver support varies by device.
- Your PC copy of **The Forest**, including TheForest.exe and the TheForest_Data folder.
- Enough free space for the game files and generated caches.

> [!WARNING]
> **Non-Adreno GPUs:** Most testing so far has been on Adreno devices. Mali, Immortalis, Xclipse and other GPUs have limited testing and may not run the game correctly—or at all. Expect possible graphical problems, crashes or low performance. Turnip drivers are for supported Adreno devices.

Reports of an overly bright sky and trouble cutting trees are being investigated.

## Get started

1. Open **[Download](https://github.com/XHYN-PH/project-peninsula/releases/latest)** and install `ProjectPeninsula-Android-Lazy-0.2.6.apk`.
2. Copy your PC game files to your device, or prepare them as a ZIP file.
3. Open the app and choose **Choose Folder** or **Choose Data Pack (ZIP)**. Select the folder or ZIP containing TheForest.exe and the TheForest_Data folder.
4. Wait for the import to finish, adjust settings if needed, and tap **Play**.

The first launch may take longer while the app prepares code and graphics caches.

## What are JIT and AOT?

Both methods prepare the PC game's code to run on your Android device:

- **JIT (Just-in-Time):** The downloadable Lazy APK prepares code on your device as needed while you play and saves a cache for later. The first run can have pauses as new code is prepared.
- **AOT (Ahead-of-Time):** You build a separate APK using your own PC game files, preparing code before playing. This can reduce pauses from code preparation, though it does not eliminate every stall. Building it requires a computer and the steps in [DEVELOPMENT.md](DEVELOPMENT.md).

For the easiest setup, download the **Lazy JIT APK** and import your own game files.

## Screenshots

<p align="center">
  <img src="docs/screenshots/forest-crash-site.png" width="48%" alt="Exploring the crash site in The Forest" />
  <img src="docs/screenshots/forest-canopy.png" width="48%" alt="Looking up at the forest canopy" />
  <img src="docs/screenshots/forest-menu.png" width="48%" alt="The Forest main menu on Android" />
  <img src="docs/shot_title_odin3.jpg" width="48%" alt="The Forest on Android" />
  <img src="docs/shot_gameplay_odin3.jpg" width="48%" alt="The Forest on Android" />
</p>

## Help

If the game does not start, check that the selected folder contains the files listed above and that your device has enough free storage. For graphical problems, try the other renderer or adjust the graphics options. You can share the app's runtime log when asking for help in Discord.

<details>
<summary><strong>Developer information and building from source</strong></summary>

The public APK uses on-device recompilation and DXVK to translate graphics to Vulkan. A separate AOT build uses your PC game files during compilation.

See [DEVELOPMENT.md](DEVELOPMENT.md) for build commands and technical references.

</details>

## Credits

- **[zwaetschge](https://github.com/zwaetschge)** — original Android runtime and foundational port work.
- **XHYN_PH** — project modifications and enhancements.
- Open-source components retain their respective licenses; see [third-party notices](THIRD_PARTY_NOTICES.md).

*The Forest belongs to its respective owners. This project is not affiliated with the game's creators.*
