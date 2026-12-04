# Changelog

## 0.2.4 – Clean-Room On-Device Cranelift Lazy JIT Edition

- **100% Clean-Room Prebuilt Lazy JIT APK (`TheForest-Android-Lazy-0.2.4.apk`, `9.4 MB`):**
  - Added an embedded Rust/Cranelift on-device x86-64 → ARM64 Lazy JIT engine (`jit/` → `libtfjit.a`, `runtime/src/w64_jit.c`, `runtime/src/modules_lazy.c`) that compiles all five Win64 PE modules (`TheForest.exe`, `fmod.dll`, `fmodstudio.dll`, `CSteamworks.dll`, `UnityImageNativePlugin.dll`) on demand directly on the Android device from the user's own PC game files.
  - **Zero game code, zero lifted functions (`0` `L_00014`/`L_00018` symbols in `libmain.so`), zero game assets** — can be built without game binaries (`./build.sh --lazy`) and distributed as a clean-room Bring-Your-Own-Files APK.
  - **Persistent On-Device Code Cache (`tfjit-v2-aarch64-<pe_sha16>.bin`):** Compiled ARM64 machine code and relocations are persisted under `Android/data/ch.plum.theforest/files/user/jit_cache/` so subsequent launches reload tens of thousands of compiled functions instantaneously.
  - **Multi-Module PE Loader & Full ISA Coverage:** Dynamic PE Import Directory (`DataDirectory[1]`) binding across all 5 Win64 images (`runtime/src/modules.c`), Boehm GC guest register + stack root scanning for JIT threads (`w64_jit_gc_push_roots`), full x87 (`Fprem`/`Fxam`/`Fnstsw`/`Fsubr`/`Fdivr`/`Fucom*`/`Fnstcw`/`Fldcw`), 8/16/32/64-bit `MUL`/`IMUL`/`DIV`/`IDIV`, memory bit-string `BT`/`BTS`/`BTR`/`BTC`, and SSE3 (`Movshdup`/`Movsldup`/`Movddup`/`Lddqu`) lowering.
- **Localized Launcher & JIT Cache Controls (`Launcher.java`, `GameImporter.java`, `res/values/strings.xml`, `res/values-de/strings.xml`):**
  - Full automatic English (default) and German localization following the Android system language across both Launcher and importer progress/error messages.
  - Added a **"Clear JIT Cache (XX.X MB)" / „JIT-Cache leeren (XX,X MB)“** button in the Lazy JIT Launcher and relaxed strict per-build SHA-256 hash rejection in Lazy JIT mode (`BuildConfig.LAZY_JIT`) so any 64-bit PC copy of *The Forest* can be imported.
- **Verified on Real Hardware (`Alldocube iPlay 60 Mini Turbo`, Snapdragon 6 Gen 1 / Adreno 710, `1280×800`):**
  - `TheForest-Android-Lazy-0.2.4.apk` (`9.4 MB`, `libmain.so` `12.7 MB`, `0` lifted symbols, 16 KiB ELF alignment, `apksigner verify` PASS).
  - Cold boot compiled `29,305` ARM64 functions (`32.7 MB` cache) across all 5 PE modules with **zero** crashes or exceptions; warm boot reloaded all `29,305` functions cleanly from disk.
  - **3D Cave Title Screen:** **23.7 fps** (`1280×800`), live FMOD Studio WASAPI → SDL3 stereo audio (`empty=0 low=0 wait=0`).
  - **3D Open-World `ForestMain_v08`:** full 3D crashed plane interior & sunlit forest with HUD at **16.0–16.8 fps** on mid-range Snapdragon 6 Gen 1 / Adreno 710, zero exceptions.

## 0.2.3 – Multi-Client WASAPI Audio Mixer Fix (Eliminates Choppy Audio)

- **Root Cause Found & Fixed — Dual WASAPI Clients Interleaving Silence (`runtime/src/wasapi.c`, `android/native/android_main.c`):**
  - *The Forest* opens **two** concurrent WASAPI render clients inside the same process: Unity 5.6's built-in FMOD (`TheForest.exe`, `2 ch 16-bit pcm`, outputting pure silence) and FMOD Studio (`fmod.dll`, `2 ch 32-bit float`, outputting the entire game soundtrack and SFX).
  - Previously, each `IAudioClient` spawned its own `pump_thread` and called `w64_audio_sink_open`, overwriting the single global `SDL_AudioStream *g_astream` so both threads pushed alternating 5–10 ms chunks of silence and real game audio sequentially into the same stream (concatenating instead of mixing!).
  - Replaced per-client pump threads with a **single shared WASAPI master mixer engine** (`master_pump_thread`, `nice -16`) that opens `g_astream` once (guarded by `g_audio_mu`), sample-accurately sums all active `started` clients with clamping, keeps each client's WASAPI ring at FMOD's requested `1920` frames (`40 ms <= 2` FMOD mixer blocks so FMOD's feeder never overruns into an unmixed block), paces output at `1:1` real-time (`240` frames / `5 ms`, gentle `480`-frame fill up to a `70–100 ms` SDL3 cushion), and reports per-client peaks and fill levels every 10 s.

## 0.2.2 – Smooth Audio Pipeline (WASAPI, AAudio & Thread Priorities)

- **Zero Synthetic Silence Gaps & Larger Audio Headroom (`runtime/src/wasapi.c`):**
  - Eliminated synthetic `0.0f` silence-padding on partial reads in `pump_thread` (previously injected audible silence gaps whenever FMOD's 1024-frame DSP mix / 10 ms waitable timer was out of phase with the pump tick); only real audio frames produced by FMOD are forwarded to SDL3.
  - Raised the WASAPI ring buffer floor from `40 ms` (`1920` frames) to **`80 ms`** (`3840` frames, staying within FMOD's 4096-frame internal ring), increased the SDL3 AudioStream queue headroom from `40 ms` to **`120 ms`** (`5760` frames) with a `5 ms` pump cadence, and clamped sleep drift across GC/loading stalls to prevent catch-up drain bursts.
  - Added detailed 10 s telemetry (`empty`, `sink_low`, `q=min..max ms`) to make future audio underrun diagnostics immediate.
- **Stable Android AAudio Buffering & Lifecycle (`android/native/android_main.c`):**
  - Disabled `SDL_HINT_ANDROID_LOW_LATENCY_AUDIO` (`"0"`) and requested `1024`-frame device callbacks (`SDL_HINT_AUDIO_DEVICE_SAMPLE_FRAMES="1024"`) before `SDL_OpenAudioDeviceStream`, eliminating `AAUDIO_PERFORMANCE_MODE_LOW_LATENCY` hardware underflows under heavy Unity + DXVK + Mono GC load.
  - Properly pauses & flushes the SDL3 audio stream on `SDL_EVENT_WILL_ENTER_BACKGROUND` and resumes cleanly on `SDL_EVENT_DID_ENTER_FOREGROUND`.
- **Real Win32 Thread Priorities & Non-Bursting Waitable Timers (`runtime/src/k32_sync.c`):**
  - Implemented real Linux `setpriority(PRIO_PROCESS, tid, nice)` in `SetThreadPriority_` (previously a no-op), giving FMOD's `THREAD_PRIORITY_TIME_CRITICAL` mixer/feeder threads `nice -16` (`ANDROID_PRIORITY_AUDIO`), `pump_thread` `nice -16`, and `wtimer_main` `nice -12` so audio outranks Unity/DXVK worker threads.
  - Clamped `wtimer_main` periodic `next_due` against wall clock to prevent wake-up bursts after pauses.

## 0.2.1 – Physical Controller & NGUI Menu Fix

- **Direct Android Hardware Controller Driver (`ForestActivity.java`, `android_main.c`):**
  - Captures physical gamepads (`dispatchKeyEvent` + `dispatchGenericMotionEvent`) directly for `KEYCODE_BUTTON_*`, `KEYCODE_DPAD_*`, `AXIS_X/Y/Z/RZ/RX/RY`, `AXIS_LTRIGGER`/`AXIS_BRAKE`, `AXIS_RTRIGGER`/`AXIS_GAS`, and `AXIS_HAT_X/Y` with smooth `0.12` deadzone into XInput slot 0, bypassing SDL3's strict `SOURCE_JOYSTICK` filter and duplicated trigger axis mapping (e.g., AYN Odin 3 built-in `Xbox Wireless Controller`).
  - Disables duplicate SDL3 gamepad events once the Java hardware pad driver is active.
- **Full Controller Menu Navigation (`user32.c`, `k32_file.c`, `tf_compat.c`, `xinput.c`):**
  - Exposes our virtual XInput gamepad (`VID_045E&PID_028E&IG_00`) through RawInput (`GetRawInputDeviceList` / `GetRawInputDeviceInfoW`) and implements Unity 5.6's HID button pipeline (`CreateFileW`, `ReadFile` → `ERROR_IO_PENDING`, `GetOverlappedResult` → `ERROR_IO_INCOMPLETE`/report, `HidD_GetPreparsedData`, `HidD_GetProductString`, `HidP_GetCaps`, `HidP_GetButtonCaps`, `HidP_GetData`, `HidP_MaxDataListLength`).
  - Fixes `UnityEngine.Input.GetKeyDown(KeyCode.JoystickButton0..9)` used by NGUI `UICamera` so `A` (Submit), `B` (Back), `Y` (Skip Intro), and `Start` (Pause / Resume) work natively across all menus without touch taps.
- **Auto-Hiding On-Screen Pad & Menu Touch Polish (`PadView.java`, `android_main.c`, `user32.c`):**
  - Automatically hides the on-screen `PadView` when a physical controller is detected at startup or used (still toggleable via the top-right `Pad` button).
  - Adds an optional Right-Stick virtual cursor ring in menus (auto-hides on Left-Stick / D-Pad input) and a 1-frame hover settle + 1 px nudge so switching from controller back to touch clicks reliably on the first tap.
- **Verified (`Samsung Galaxy Tab S8 Ultra`, `0.2.1`):**
  - 100% controller-only flow verified end-to-end: Title Screen → `SINGLE PLAYER (A)` → `NEW GAME (A)` → `B` (`BACK`) → `SINGLE PLAYER (A)` → `NEW GAME (A)` → `NORMAL (A)` → `ForestMain_v08` load → `Y` crash-intro skip → `Start` Pause menu → `CONTINUE (A)` resume; FMOD audio `0 of 1000 blocks short`.

## 0.2.0 – 3.3×–3.6× Open-World Performance Overhaul & Crisp Mobile Preset

- **99.3% `-O2` Coverage (`614.5 / 619` units, APK `79.8 MB → 64 MB`):**
  - Added a lock-free Boehm GC guest stack root scanner (`w64_gc_push_guest_roots` via `GC_push_other_roots` in `core.c` / `mono_bridge.c`), eliminating the `-O2` Mono deserialization regression and freeing all 8 units `TheForest/recomp_funcs_0038..0045` to `-O2`.
  - Narrowed the NGUI/Unity `-O0` window from 8 units (`0017..0024`) down to **4.5 units** (`0019..0022` + cold tail of `0018` from `L_000140237E10` via `#pragma clang optimize off` in `tools/patch_gen.py`), dropping main-thread `-O0` time to **3.6%**.
- **Lock-Free Linux `SYS_futex` Semaphores & Mobile Worker Cap:**
  - Replaced `pthread_mutex`/`pthread_cond` on `H_SEM` (`runtime/src/k32_sync.c`) with lock-free `_Atomic int32_t` + direct `FUTEX_WAIT_PRIVATE`/`FUTEX_WAKE_PRIVATE` + adaptive spin.
  - Defaulted logical CPU count on Android to `4` (overridable via `W64_NCPU`) to eliminate big.LITTLE scheduler contention, cutting `ReleaseSemaphore` overhead from `19.1%` to `3.4%` and halving kernel `sys` CPU time.
- **Native ARM64 NEON & Intrinsic Hot-Path Replacements (`tools/patch_gen.py`):**
  - Replaced lifted x86-64 4-bone skinned mesh loops (`L_000140426D00`, `L_000140427B70`) with native ARM64 NEON (`vfmaq_f32`/`vfmaq_laneq_f32`/`vbslq_f32`).
  - Replaced lifted FMOD Vorbis Huffman & 128-bit bitstream jump-table loops (`L_0001800055A0`, `L_0001800022D0`) with native `__builtin_bitreverse32` and `unsigned __int128` shifts.
  - Replaced `GetGfxDevice()` (`L_0001402C1C00`) with a direct TLS read (`w64_tls_get`), plus native CRT `memcpy`/`memmove`/`memset`/`memcmp`/`fmodf`/`fmod`.
- **Runtime & Compiler Fast Paths:**
  - Enabled `-O3 -march=armv8.2-a` on Mono Boehm, `libmain.so`, and DXVK; added `HT_BITS=19` dispatch table, constant-folded `GVA(abs)` + hardware `op_bsf`/`op_bsr`, `NK_REG4`/`NK_REG8` + 64-entry `t_kcache` COM fast path, and `mono_bridge` `host_fn`/`is_simple` icall fast path (98% hit rate).
- **Crisp Mobile Graphics Preset (`QualityPreset.java` + Launcher Button):**
  - Automatically seeds `registry.dat` on first install (or once on upgrade from `0.1.0`) with full-resolution textures (`FullRes`), `FXAA`, mobile-tuned shadows/draw distance, and `LowQualityPhysics=1`, while preserving all user changes made under `OPTIONS → GRAPHICS` and offering a one-tap preset button in `Launcher`.
- **Verified Performance (`Samsung Galaxy Tab S8 Ultra`, Snapdragon 8 Gen 1 / Adreno 730, `1280×800`):**
  - Title Screen (3D Cave): **60.4 fps** (`p50 = 16.5–16.7 ms`, `0` frames ≥ 30 ms).
  - Open-World `ForestMain_v08` (PC Medium, pure-CPU comparison): `9.8 fps` (`102.1 ms`) → **19–21 fps** (`47.9–50.1 ms`, **2.13× pure-CPU speedup**).
  - Open-World `ForestMain_v08` (out-of-the-box `0.2.0` Crisp Mobile Preset): **30.9–34.2 fps** (`p50 = 27.5–32.6 ms`, `p95 = 37.2–38.4 ms`, `gp = 0 ms`, **3.3×–3.6× speedup**), `0` exceptions, same-PID background/resume verified.

## 0.1.0 – Initial Android Static Recompilation (`arm64-v8a`)

- **5-Module Static x86-64 → ARM64 Recompilation:** Lifted **246,400 functions** across `TheForest.exe` (231,740), `fmodstudio.dll` (9,321), `fmod.dll` (4,196), `CSteamworks.dll` (981), and `UnityImageNativePlugin.dll` (162) into 619 C units compiled natively into `libmain.so` (603/619 units = 97.4% at `-O2 -march=armv8.2-a`, 16 units at `-O0` for Unity/NGUI stability; APK `79.8 MB`).
- **Native ARM64 Unity Mono 4.8 (`unity-5.6-mbe`):** Cross-compiled Boehm-GC Mono runtime + ARM64 Win64-ABI trampolines and 13 bundled open-source BCL DLLs, including a `Thread.Start(object)` compatibility fix for `AstarPath` / `mutantController` (`0` exceptions on world load).
- **Direct3D 11 → Vulkan 1.1 (DXVK Native 1.9.2b):** Android WSI bridge, `dxvk-async` (2 compiler threads), and persistent Adreno `VkPipelineCache` (`vk_pipeline.cache`) + `app_process64.dxvk-cache`.
- **FMOD Studio Audio (WASAPI → SDL3):** Native `IAudioClient` / `IAudioRenderClient` bridge to 48 kHz stereo SDL3 output (`0 of 1000 blocks short`).
- **Controls & Android Launcher:** Physical XInput gamepad support, toggleable on-screen `PadView` with touch-look and menu tap-to-click, resolution scaling toggle (`1280×720` default or native), SAF folder import, and automatic ZIP64 companion data-pack extraction (`theforest-data-0.1.0.zip`, `1.99 GB`).
- **AYN Odin 3 (`Adreno 830`, Android 15, `1280×720`) Verification:**
  - Title Screen (3D Cave): **59.7–60.3 fps** (`p50 = 16.5–16.8 ms`, `p95 = 19.0–20.3 ms`, `0` frames ≥ 30 ms steady-state, `1.11 GB` PSS).
  - Open-World `ForestMain_v08`: `7.8 s` load + `9.8 s` activation (`0` exceptions), **14.1–16.3 fps** outdoor gameplay (`p50 = 68.1–71.7 ms`, `2.07 GB` PSS), background/resume verified with same PID.
