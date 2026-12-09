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

After a plane crash, survival begins on a remote peninsula. **Project Peninsula** takes its name from that setting and brings the PC version of **The Forest** to Android with touch controls and controller support. Based on the original Android runtime by [zwaetschge](https://github.com/zwaetschge), enhanced by XHYN_PH.

> [!NOTE]
> **In development:** Single-player gameplay is running, and the port is still in development. Bugs, crashes and visual problems remain; full-game stability and device compatibility are still being worked on.

> [!IMPORTANT]
> The download does not include the game. You need your PC copy of **The Forest** and its files to play.

Choose your resolution and frame rate in the launcher, then play with **touch controls or a controller**.

## Screenshots

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/forest-crash-site.png" alt="Searching the crash site" /><br><sub>Searching the crash site</sub></td>
    <td width="50%"><img src="docs/screenshots/forest-canopy.png" alt="Looking up through the forest" /><br><sub>Looking up through the forest</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/shot_title_odin3.jpg" alt="The Forest main menu" /><br><sub>The Forest main menu</sub></td>
    <td width="50%"><img src="docs/shot_gameplay_odin3.jpg" alt="Exploring the peninsula" /><br><sub>Exploring the peninsula</sub></td>
  </tr>
</table>

## Requirements

- An **ARM64 Android device** running **Android 10 or newer**.
- Vulkan 1.1 or newer for the default renderer. Graphics-driver support varies by device.
- Your PC copy of **The Forest**, including TheForest.exe and the TheForest_Data folder.
- Enough free space for the game files and generated caches.

> [!WARNING]
> **Non-Adreno GPUs:** Most testing so far has been on Adreno devices. Mali, Immortalis, Xclipse and other GPUs have limited testing and may not run the game correctly—or at all. Expect possible graphical problems, crashes or low performance. Turnip drivers are for supported Adreno devices.

> [!WARNING]
> **Device warming:** The game can make your device warm up quickly, especially during long sessions or at higher settings. Performance can drop as the device heats up.

## Get started

1. Open **[Download](https://github.com/XHYN-PH/project-peninsula/releases/latest)** and install the latest **Lazy JIT APK**.
2. Copy your PC game files to your device, or prepare them as a ZIP file.
3. Open the app and choose **Choose Folder** or **Choose Data Pack (ZIP)**. Select the folder or ZIP containing TheForest.exe and the TheForest_Data folder.
4. Wait for the import to finish, adjust settings if needed, and tap **Play**.

The first launch may take longer while the app prepares code and graphics caches.

Your game folder should look similar to this. **Keep the rest of the game files too**; this shows only the key items:

```text
The Forest/
├── TheForest.exe
└── TheForest_Data/
    ├── globalgamemanagers
    ├── Managed/
    ├── Plugins/
    └── ...
```

## How it works

Your PC game is adapted to run on Android in three parts:

```mermaid
flowchart LR
    Game["Your PC game"] --> Code["Game code"]
    Game --> Windows["Windows functions"]
    Game --> Graphics["Game graphics<br/>(Direct3D 11)"]

    Code --> Recompile["Recompiled for ARM64"] --> CPU["Android CPU"]
    Windows --> Runtime["Compatibility runtime"] --> Android["Android services"]
    Graphics --> DXVK["DXVK"] --> Vulkan["Vulkan / Android GPU"]
```

**DXVK translates the graphics** so the game can draw using Vulkan. The compatibility runtime supplies the Windows functions the game needs; it does not start a complete Windows operating system.

The downloadable JIT build translates PC CPU instructions as needed, which is a form of CPU emulation. AOT prepares code ahead of time; some builds may still use JIT for code that was not prepared.

## What are JIT and AOT?

Both methods prepare the PC game's code to run on your Android device:

- **JIT (Just-in-Time):** The downloadable Lazy APK prepares code on your device as needed while you play and saves a cache for later. The first run can have pauses as new code is prepared.
- **AOT (Ahead-of-Time):** You build a separate APK using your own PC game files, preparing code before playing. This can reduce pauses from code preparation, though it does not eliminate every stall. Building it requires a computer and the steps in [DEVELOPMENT.md](DEVELOPMENT.md).

For the easiest setup, download the **Lazy JIT APK** and import your own game files.

## Known issues

- **Reported ·** [Overly bright sky and lighting](https://github.com/XHYN-PH/project-peninsula/issues/1).
- **Reported ·** [Axe hits may not cut down trees](https://github.com/XHYN-PH/project-peninsula/issues/2).
- **Investigating ·** Sound event errors appeared in one session after menu transitions; their cause and effect need more testing.

Fixes and refinements are planned for future updates; progress depends on reproducing and diagnosing each issue.

## Report a problem

**No log, no fix:** without a log, we may not have enough information to reproduce or diagnose the problem. Please send a useful report with your log instead of only saying that the game is broken.

1. Reproduce the issue and note what you were doing.
2. After reproducing the problem, return to the launcher, open **View Runtime Log**, and tap **Copy**. Paste the log into a text file or a message. The viewer shows the recent portion of the log; if possible, also attach the full `runtime.log` from the app's `user` folder.
3. Include your **device model, GPU, Android version, app version, selected driver and renderer**, plus what happened and how to reproduce it. A screenshot or video helps with visual issues.
4. Send the report in [Discord](https://discord.gg/C6x8ZXBjvg) or open a [GitHub issue](https://github.com/XHYN-PH/project-peninsula/issues). Remove any personal information from logs before sharing.

If no log was created, say that in the report and include the steps and device details so we can investigate the logging problem too.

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
