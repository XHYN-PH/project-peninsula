# Project Peninsula — development

For installation, see the [README](README.md).

## Architecture

The Android host and compatibility runtime use SDL3 and a D3D11-to-Vulkan graphics bridge. The launcher exposes DXVK Native 1.9.2b and 2.6.9-gplall options; check device capabilities before selecting a backend. The public release uses on-device Lazy JIT. A separate AOT build uses the user's PC binaries during compilation.

## Build

The repository's `build.sh` uses Docker. From the repository root:

```sh
# Lazy JIT; no PC game files required for the build
./build.sh --lazy

# AOT using your own PC game folder
./build.sh "/path/to/The Forest"
```

Outputs are placed under `out/`. Consult `build.sh` and `tools/build.sh` for arguments, toolchain details and signing configuration. AOT builds and runtime game data depend on the input game version.

## Source and references

- `android/` — launcher, Android host and controls.
- `runtime/` and `jit/` — compatibility and recompilation runtime.
- `gfx/` — graphics bridge and DXVK preparation.
- `tools/` — build and dependency scripts.
- [Port status and verification ledger](port/RECOMP_STATUS.md) — historical upstream results; verify the title and version before applying a benchmark to this fork.
- [Changelog](CHANGELOG.md) — historical version notes; [releases](https://github.com/XHYN-PH/project-peninsula/releases) document current public builds.
- [Third-party notices](THIRD_PARTY_NOTICES.md).

Upstream runtime and original port work: [zwaetschge](https://github.com/zwaetschge).
