# The Forest – Static Recompilation Status

Technical log of the native Android (`arm64-v8a`) static recompilation of **The Forest** (Unity `5.6.5p4`, Win64, Direct3D 11, Mono 2.0/4.8 scripting, FMOD Studio).

## Lifted Win64 PE Modules

All five native Win64 binaries are rebased to non-overlapping virtual addresses (`tools/rebase.py`), cataloged from `.pdata` (`tools/pdata_catalog.py`), lifted to portable C with `pcrecomp` (`tools/lift_module.sh` + `tools/patches/pcrecomp-theforest.patch`), post-processed (`tools/patch_gen.py`), and compiled directly into `libmain.so` via the Android NDK (`android/native/CMakeLists.txt`).

| Module | Base VA | SHA-256 | Lifted Functions | C Units | `-O2` / `-O0` |
|---|---|---|---:|---:|---|
| `TheForest.exe` | `0x140000000` | `2e93a06b8bd865d5aa0ee7257adc7cdfd3d3b8bd182584ef77d7df6bb936c943` | 231,740 | 580 | 575.5 `-O2` / 4.5 `-O0` |
| `TheForest_Data/Plugins/fmod.dll` | `0x180000000` | `76157845d72b2144c755f66c9359ba24a2f173e1518afac0d058626f70b6ec9a` | 4,196 | 11 | 11 `-O2` |
| `TheForest_Data/Plugins/fmodstudio.dll` | `0x181000000` | `cf9bbdebab60ec6212d2222788c95e326d901c6dc47b106c4e63c5f9261ad3e5` | 9,321 | 24 | 24 `-O2` |
| `TheForest_Data/Plugins/CSteamworks.dll` | `0x182000000` | `014b8d88f40584ec724c06abcdefcc40e81a4246da692a3468d7b6b6f243fc8f` | 981 | 3 | 3 `-O2` |
| `TheForest_Data/Plugins/UnityImageNativePlugin.dll` | `0x182100000` | `061ba680e7c3e63fd9bf077e3e76c207dc3a8fb22b2365dcd3472bc67c52f051` | 162 | 1 | 1 `-O2` |
| **Total** | | | **246,400** | **619** | **614.5 `-O2` (99.3%) / 4.5 `-O0`** |

### Selective `-O0` Bisect & `0.2.0` Optimizations (`config/o0_host.txt`, `tools/patch_gen.py`)

Compiling **614.5 of 619 units (99.3%)** at `-O2 -march=armv8.2-a` shrinks `libmain.so` from `708 MB` (`-O0`) → `207 MB` (`0.1.0`) → **`167 MB`** (`0.2.0`, APK `64 MB`):

- **Boehm GC Guest Stack Root Scanner (`0038..0045` freed to `-O2`):** `w64_gc_push_guest_roots()` registered via `GC_push_other_roots` scans all live guest Win64 stacks/CPU contexts lock-free, permanently fixing the `ItemDatabase.OnEnable()` `-O2` Mono GC regression (`0` exceptions on world load).
- **Narrowed NGUI/Unity `-O0` Window (`0017`, `0018[0..199]`, `0023`, `0024` freed to `-O2`):** Only `TheForest/recomp_funcs_0019..0022` plus the cold tail of `0018` (`L_000140237E10+`, wrapped with `#pragma clang optimize off`) remain `-O0` — dropping main-thread `-O0` profile time to **3.6%**.
- **Lock-Free `SYS_futex` Semaphores & `W64_NCPU=4` Android Default:** `runtime/src/k32_sync.c` replaces `pthread_mutex`/`pthread_cond` on `H_SEM` with atomic `FUTEX_WAIT_PRIVATE`/`FUTEX_WAKE_PRIVATE` + adaptive spin; capping Android default logical CPUs to `4` eliminates big.LITTLE worker contention (`ReleaseSemaphore` `19.1% → 3.4%`, kernel `sys` CPU halved).
- **Native ARM64 NEON & Intrinsic Replacements (`tools/patch_gen.py`):** 4-bone skinned mesh blending (`L_000140426D00`, `L_000140427B70`), FMOD Vorbis Huffman bit-reverse & 128-bit bitstream advance (`L_0001800055A0`, `L_0001800022D0`), direct TLS `GetGfxDevice()` (`L_0001402C1C00`), and native CRT `memcpy`/`memmove`/`memset`/`memcmp`/`fmodf`/`fmod`.
- **Runtime Fast Paths:** `-O3 -march=armv8.2-a` on Mono Boehm / `libmain.so` / DXVK, `HT_BITS=19` dispatch table, constant-folded `GVA(abs)` + hardware `op_bsf`/`op_bsr`, `NK_REG4`/`NK_REG8` + 64-entry `t_kcache` COM dispatch, and `mono_bridge` `host_fn`/`is_simple` icall fast path (98% hit rate).

## Runtime & Subsystems

- **Native ARM64 Unity Mono (`unity-5.6-mbe`)**: Cross-compiled static ARM64 Mono 4.8 runtime with Boehm GC (`tools/build_mono_android.sh`, `tools/patches/mono-unity56-android.patch`) bridged to the lifted Unity 5.6 player via `runtime/src/mono_bridge.c` and ARM64 Win64-ABI trampolines (`runtime/src/mono_tramp.S`). Includes a patched open-source `mscorlib.dll` (`System.Threading.Thread.Start(object)` compatibility with `AstarPath` / `mutantController` worker threads), bundled in `assets/mono_bcl/`.
- **Direct3D 11 → Vulkan 1.1**: `gfx/hp_d3d11.cpp` bridges lifted Win64 COM calls into **DXVK Native 1.9.2b** (`gfx/dxvk/prepare.py`, `gfx/dxvk/shaders.py`) with Android WSI, `dxvk-async` (2 compiler threads), and persistent Adreno `VkPipelineCache` (`vk_pipeline.cache`) + `app_process64.dxvk-cache`.
- **Audio (FMOD Studio + Multi-Client WASAPI Mixer → SDL3/AAudio, `0.2.3`)**: Both Unity 5.6's built-in FMOD (`2 ch 16-bit pcm`) and FMOD Studio (`fmod.dll`, `2 ch 32-bit float`) open concurrent WASAPI render clients; `runtime/src/wasapi.c` runs a **single shared WASAPI master mixer engine** (`master_pump_thread`, `nice -16`) that sample-accurately sums all active `started` clients into one guarded `SDL_AudioStream` (`android/native/android_main.c`, non-low-latency `1024`-frame AAudio, paused/flushed on background). Each client keeps FMOD's requested `1920`-frame (`40 ms <= 2` mixer blocks) WASAPI ring while downstream SDL3 holds a `70–100 ms` cushion paced at `1:1` real-time (`240` frames / `5 ms`). `runtime/src/k32_sync.c` maps Win32 `SetThreadPriority_` to real Linux `setpriority` (`nice -16` for FMOD `TIME_CRITICAL`, `nice -12` for waitable timers). (`0.2.3` signed APK SHA-256: `9f6a2bd0e41dc11844a2bf9fbb3b0596c84c602c8c005bb9419352e77c59a951`.)
- **Input & Android Shell**: Direct Android hardware gamepad driver (`ForestActivity.java` → `nativeSetHwPad` → `runtime/src/xinput.c`) plus virtual XInput RawInput/HID device (`VID_045E&PID_028E&IG_00` across `user32.c`, `k32_file.c`, `tf_compat.c`) so both Rewired gameplay controls and Unity 5.6 NGUI menu buttons (`KeyCode.JoystickButton0..9`) work natively without touch. `PadView.java` auto-hides when a physical controller is present and remains toggleable via the top-right `Pad` button. `Launcher.java` / `GameImporter.java` support SAF folder import, manual ZIP/ZIP64 import, and automatic Plum Hub ZIP64 unpacking from `Android/obb/ch.plum.theforest/`.
- **Offline Steamworks Stub**: `runtime/src/steam.c` stubs `CSteamworks` / `SteamAPI` for full offline singleplayer operation.

## Clean-Room On-Device Cranelift Lazy JIT (`0.2.4`)

In addition to the static AOT pipeline above, `build.sh --lazy` builds a **100% clean-room** APK (`out/TheForest-Android-Lazy-0.2.4.apk`, `9.4 MB`, `libmain.so` `12.7 MB`, **0** statically lifted `L_00014`/`L_00018` symbols, SHA-256 `9c5060bc7b295e86c316ea7077db32521e3a1b749be2b915e86492f94e513503`):

- **Rust/Cranelift Multi-Image Engine (`jit/` → `libtfjit.a`, `runtime/src/w64_jit.c`, `runtime/src/modules_lazy.c`):** Loads all 5 Win64 PE images at runtime, resolves PE Import Directories (`DataDirectory[1]`) across modules (`runtime/src/modules.c`), compiles `.pdata` functions on demand to native ARM64 (`aarch64`) or x86-64 host code, and persists unpatched templates + relocations in `jit_cache/tfjit-v2-<arch>-<pe_sha16>.bin`.
- **ISA & Runtime Completeness:** Full x87 (`Fprem`/`Fxam`/`Fnstsw`/`Fsubr`/`Fdivr`/`Fucom*`/`Fnstcw`/`Fldcw`), 8/16/32/64-bit one-operand `MUL`/`IMUL`/`DIV`/`IDIV`, memory bit-string `BT`/`BTS`/`BTR`/`BTC`, SSE3 (`Movshdup`/`Movsldup`/`Movddup`/`Lddqu`), `SE_TAIL_PENDING` tail-call dispatch, and Boehm GC guest register + stack root scanning (`w64_jit_gc_push_roots`).
- **Hardware Verification — Alldocube iPlay 60 Mini Turbo (`Adreno 710`, Snapdragon 6 Gen 1, `1280×800`, `0.2.4` Lazy JIT):**
  - Cold boot compiled `29,305` ARM64 functions (`32.7 MB` `tfjit-v2-aarch64-b5c14ce346bb1983.bin`), **0** crashes, **0** Mono/Astar/ItemDatabase exceptions; warm boot reloaded all `29,305` functions from disk immediately.
  - **3D Cave Title Screen:** **23.7 fps** (`1280×800`), live FMOD Studio WASAPI → SDL3 stereo audio (`empty=0 low=0 wait=0`).
  - **3D Open-World `ForestMain_v08`:** `Load ForestMain_v08: 22.17 s`, `Activation: 19.70 s`, full 3D crashed plane interior & sunlit pine forest + HUD at **16.0–16.8 fps**.

## Hardware Verification — Samsung Galaxy Tab S8 Ultra (`Adreno 730`, Snapdragon 8 Gen 1, `0.2.0` / `0.2.1`)

Measured on signed release APKs `out/TheForest-Android-0.2.0.apk` and `out/TheForest-Android-0.2.1.apk` (`64 MB`, `0.2.1` SHA-256 `5fe13808814f40acf7e7377269af142bc1984ec8275d341a7e751d4cdc50bb91`) with `HP_STUTTER=1;HP_SYNC_INTERVAL=0` at default `1280×800` render resolution and default `W64_NCPU=4`:

| Check | Result |
|---|---|
| **In-Place Upgrade (`0.1.0 → 0.2.0 → 0.2.1`)** | `pm install -r` succeeded cleanly with matching `work/release.keystore` signature |
| **Controller-Only NGUI Menus & Gameplay (`0.2.1`)** | End-to-end zero-touch flow verified: Title Screen → `SINGLE PLAYER (A)` → `NEW GAME (A)` → `B` (`BACK`) → `SINGLE PLAYER (A)` → `NEW GAME (A)` → `NORMAL (A)` → `ForestMain_v08` → `Y` crash-intro skip → `Start` Pause menu → `CONTINUE (A)` resume; `PadView` auto-hidden; `0 of 1000 blocks short` audio |
| **Auto-Seeded Crisp Mobile Preset** | `QualityPreset.ensureDefault()` seeded 35 Unity `PlayerPrefs` keys (`FullRes` textures + `FXAA` + mobile shadows/physics) into `registry.dat` |
| **Title Screen (3D Cave + Menu)** | **60.4 fps**, `p50 = 16.5–16.7 ms`, `p95 = 18.9–19.8 ms`, `0` frames ≥ 30 ms steady-state, `gp = 0(0ms)` |
| **New Game → `ForestMain_v08` Load** | `Load ForestMain_v08: 14.42 s`, `Activation: 7.93 s`, **`0` Astar/Mono/ItemDatabase exceptions** |
| **Open-World `ForestMain_v08` (PC Medium, pure-CPU)** | `9.8 fps` (`102.1 ms` in `0.1.0`) → **19–21 fps** (`47.9–50.1 ms` in `0.2.0` — **2.13× pure-CPU speedup**) |
| **Open-World `ForestMain_v08` (`0.2.0` Default Preset)** | **30.9–34.2 fps** (`p50 = 27.5–32.6 ms`, `p95 = 37.2–38.4 ms`, `pres p50 = 0.4–0.5 ms`, `gp = 0(0ms)` — **3.3×–3.6× faster** than `0.1.0`!) |
| **In-Game Memory** | `2.98 GB` PSS (`2,979,586 KB`, Native Heap `203 MB`, Graphics `1,378 MB`) |
| **Background / Resume Lifecycle** | `KEYCODE_HOME` → `[android] paused (surface detached)` → relaunch resumes **same PID (`25419`)** cleanly at `p50 = 27.5 ms` |

## Hardware Verification — AYN Odin 3 (`Adreno 830`, Android 15, `0.1.0` Baseline)

Measured on release APK `out/TheForest-Android-0.1.0.apk` (`79,791,910` bytes, SHA-256 `5a50e034acc8bb8d5d3a9548d91113e7e1c8993b9bd79210d5ddaa3b91194662`) with `HP_STUTTER=1` at default `1280×720` render resolution:

| Check | Result |
|---|---|
| **ZIP64 Data Pack Auto-Unpack** | `theforest-data-0.1.0.zip` (`1,991,080,142` B, 277 files) unpacked automatically from `Android/obb/ch.plum.theforest/`, all 5 PE SHA-256 verified, ZIP cleaned |
| **Title Screen (3D Cave + Menu)** | **59.7–60.3 fps**, `p50 = 16.5–16.8 ms`, `p95 = 19.0–20.3 ms`, `p99 = 20.1–21.5 ms`, `0` frames ≥ 30 ms steady-state, `gp = 0(0ms)` |
| **Title Screen Memory** | `1.11 GB` PSS (`1,114,842 KB`) |
| **New Game → `ForestMain_v08` Load** | `Load ForestMain_v08: 7.83 s` (`7,833 ms`), `Activation: 9.77 s` (`9,767 ms`), **`0` Astar/Mono/ItemDatabase exceptions** |
| **3D Open-World Forest Gameplay** | **14.1–16.3 fps** (`p50 = 68.1–71.7 ms`, `p95 = 74.9–81.5 ms`, `p99 = 78.0–88.0 ms`, `gp = 0(0ms)` steady-state), waking up in crashed plane, walking outside into sunlit pine forest, red plane axe, touch-look & HUD verified |
| **In-Game Memory** | `2.07 GB` PSS (`2,065,703 KB`, Graphics `204 MB`, Native Heap `332 MB`) |
| **FMOD WASAPI Audio** | Live stereo ambient & SFX (`peak 0.053–0.163`, `0 of 1000 blocks short`) |
| **Background / Resume Lifecycle** | `KEYCODE_HOME` → `[android] paused (surface detached)` + `vk_pipeline.cache` (`7.2 MB`) & `app_process64.dxvk-cache` (`201 KB`) saved → relaunch resumes **same PID** (`14.4–14.6 fps`, audio active) |

## Known Limitations

- **Multiplayer / Steamworks:** Stubbed offline (`runtime/src/steam.c`); singleplayer (`Normal`, `Hard`, `Hard Survival`, `Peaceful`) works fully offline.
- **GPU Coverage:** Verified on Qualcomm Adreno 710 (Lazy JIT), Adreno 730, and Adreno 830; Mali and Xclipse GPUs are untested.
