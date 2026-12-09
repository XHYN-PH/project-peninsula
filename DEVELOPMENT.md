# Project Peninsula — development

For installation, see the [README](README.md).

## Architecture

The Android host and compatibility runtime use SDL3 and a D3D11-to-Vulkan graphics bridge. The launcher exposes DXVK Native 1.9.2b and 2.6.9-gplall options; check device capabilities before selecting a backend. The public release uses on-device Lazy JIT. A separate AOT build uses the user's PC binaries during compilation.

## Runtime and dependencies

The Forest uses a Unity 5.6.5p4 Win64 player with a native ARM64 Unity Mono bridge and FMOD audio. The AOT pipeline lifts the user-supplied executable and native plugins to C; the Lazy APK uses the on-device `tfjit` compiler. `runtime/src/mono_bridge.c` connects managed Unity calls to the runtime.

`tools/fetch_deps.sh` selects SDL 3.2.12, `dxvk-native` `native-1.9.2b`, `dxvk-gplall` `v2.6.9`, Unity Mono and pcrecomp. See the script for exact revisions and local patches; the static AOT build checks the supplied PC binary hashes.

## Build

The repository's `build.sh` uses Docker. From the repository root:

```sh
# Lazy JIT; no PC game files required for the build
./build.sh --lazy

# AOT using your own PC game folder
./build.sh "/path/to/The Forest"
```

Outputs are placed under `out/`. Consult `build.sh` and `tools/build.sh` for arguments, toolchain details and signing configuration. AOT builds and runtime game data depend on the input game version.

## Verification and diagnostics

Record the repository and dependency revisions, build mode, APK identity, device/GPU, driver, renderer, resolution and cache state when comparing results. Check gameplay, controls, visual output and pause/resume separately; a successful build alone does not establish device compatibility. Use the launcher log controls and the repository's issue form to capture a reproducible report.

## Source and references

- `android/` — launcher, Android host and controls.
- `runtime/` and `jit/` — compatibility and recompilation runtime.
- `gfx/` — graphics bridge and DXVK preparation.
- `tools/` — build and dependency scripts.
- [Port status and verification ledger](port/RECOMP_STATUS.md) — historical upstream results; verify the title and version before applying a benchmark to this fork.
- [Changelog](CHANGELOG.md) — historical version notes; [releases](https://github.com/XHYN-PH/project-peninsula/releases) document current public builds.
- [Third-party notices](THIRD_PARTY_NOTICES.md).

Upstream runtime and original port work: [zwaetschge](https://github.com/zwaetschge).
