# The Forest – Android-Port (Clean-Room Lazy JIT & statische Rekompilierung)

Ein nativer Android-Port (`arm64-v8a`) der PC-Version von **The Forest** (Unity 5.6.5p4, Win64, Direct3D 11, FMOD Studio), verfügbar in **zwei Modi** auf derselben nativen Android-Runtime (**Unity Mono 4.8** ARM64 Boehm GC, **DXVK Native 1.9.2b** D3D11 → Vulkan 1.1 und nativer Multi-Client-**WASAPI-→-SDL3/AAudio**-Mixer — kein Wine, kein Box64):

1. **Clean-Room On-Device Lazy JIT (`v0.2.4`, fertige APK verfügbar — eigene PC-Spieldateien erforderlich):** Integriert einen Clean-Room-Rust/Cranelift-JIT-Compiler (`jit/` → `libtfjit.a`), der `TheForest.exe` und die vier nativen Win64-Plugins (`fmod.dll`, `fmodstudio.dll`, `CSteamworks.dll`, `UnityImageNativePlugin.dll`) direkt auf dem Android-Gerät bei Bedarf von x86-64 nach ARM64 übersetzt und dauerhaft auf dem Gerät cacht (`jit_cache/`). Die **9,4 MB** große Lazy-JIT-APK enthält **keinerlei Spielcode, keine gelifteten Funktionen und keine Spiel-Assets** — einfach installieren und die eigenen PC-Spieldaten importieren.
2. **Statische AOT-Rekompilierung (selbst bauen):** Übersetzt alle **246.400 Funktionen** in **619 C-Units** vorab nach C und kompiliert sie nativ mit Clang `-O2 -march=armv8.2-a` für maximale Bildrate. Da eine statisch rekompilierte APK aus deinen lokalen PC-Binaries übersetzten Code enthält, wird keine AOT-APK verteilt — baue sie lokal nur für den Eigengebrauch via `./build.sh "/pfad/zu/The Forest"`.

**Es werden keinerlei Spieldateien verteilt.** Du benötigst deine eigene, legal erworbene PC-Version von *The Forest* (`TheForest.exe` + `TheForest_Data/`). *The Forest* ist © Endnight Games Ltd.; dieses Projekt steht in keiner Verbindung zum Hersteller.

*English version: [README.md](README.md)*

## Screenshots

<table>
  <tr>
    <td width="50%"><img src="docs/shot_title_odin3.jpg" alt="3D-Höhlen-Titelbildschirm auf dem AYN Odin 3 mit 60 fps"><br><sub>3D-Höhlen-Titelbildschirm auf dem AYN Odin 3 (1280×720), stabile 60 fps</sub></td>
    <td width="50%"><img src="docs/shot_crash_odin3.jpg" alt="Aufwachen im Flugzeugwrack auf dem AYN Odin 3"><br><sub>Aufwachen im abgestürzten Flugzeugwrack mit eingeblendetem PadView</sub></td>
  </tr>
  <tr>
    <td colspan="2" align="center"><img src="docs/shot_gameplay_odin3.jpg" width="75%" alt="3D-Wald-Gameplay im Freien auf dem AYN Odin 3"><br><sub>3D-Wald-Gameplay im Freien auf dem AYN Odin 3 (1280×720): Kiefernwald, Flugzeugaxt, HUD, FMOD-Audio</sub></td>
  </tr>
</table>

## Status

Spielbarer Singleplayer (`0.2.4`). Auf echter Android-Hardware verifiziert (**AYN Odin 3**, **Samsung Galaxy Tab S8 Ultra** und **Alldocube iPlay 60 Mini Turbo**): Boot, 3D-Höhlen-Titelbildschirm, vollständige NGUI-Menüsteuerung per Controller (`A`/`B`/`Y`/`Start`, Sticks, Steuerkreuz), Neues Spiel, `ForestMain_v08`-Open-World-Laden (`0` Mono-/Astar-/ItemDatabase-Exceptions), Flugzeugabsturz-Intro & Skip, 3D-Wald-Erkundung im Freien, ruckelfreies FMOD-Studio-Audio (WASAPI → SDL3/AAudio), direkter Android-Controller-Treiber + automatisch ausgeblendetes On-Screen-`PadView`, automatische EN/DE-Launcher-Lokalisierung, automatisches Entpacken von ZIP64-Datenpaketen, automatisches Mobil-Grafik-Preset beim Erststart (`FullRes`-Texturen + `FXAA`) sowie persistenter On-Device-JIT-Cache (`tfjit-v2-aarch64-*.bin`) + Adreno-`VkPipelineCache`. Technisches Protokoll: [`port/RECOMP_STATUS.md`](port/RECOMP_STATUS.md).

| Gerät | Modus | GPU | Auflösung | Titelbildschirm | 3D-Wald (Open World) | RAM (PSS) |
|---|---|---|---|---|---|---|
| Samsung Galaxy Tab S8 Ultra (Snapdragon 8 Gen 1) | Statisch AOT (`0.2.0`) | Adreno 730 | 1280×800 | **60,4 fps** (`p50 = 16,5–16,7 ms`) | **30,9–34,2 fps** (`p50 = 27,5–32,6 ms`) | `2,98 GB` In-Game |
| AYN Odin 3 (Android 15, Snapdragon 8 Elite) | Statisch AOT (`0.1.0`) | Adreno 830 | 1280×720 | **59,7–60,3 fps** (`p50 = 16,5–16,8 ms`) | `0.1.0`: `14,1–16,3 fps`; `0.2.x` zielt auf **~50–60 fps** | `1,11 GB` Titel / `2,07 GB` In-Game |
| Alldocube iPlay 60 Mini Turbo (Snapdragon 6 Gen 1) | **Clean-Room Lazy JIT (`0.2.4`)** | Adreno 710 | 1280×800 | **23,7 fps** (`29.305` gecachte Fkt., `32,7 MB` Cache) | **16,0–16,8 fps** (Flugzeugwrack & 3D-Wald, `0` Exceptions) | ca. 2,1 GB |

Voraussetzungen: `arm64-v8a`-Android 10+ (API 29+), Vulkan 1.1, **ab ca. 6 GB RAM**, ca. 2,2 GB freier Speicher für Spieldaten sowie Shader-/JIT-Caches. Verifiziert auf Qualcomm Adreno 710, Adreno 730 und Adreno 830; Mali-/Xclipse-GPUs sind ungetestet.

## Voraussetzungen für den Build

- Deine eigene PC-Installation von **The Forest** (Win64, Unity `5.6.5p4`) mit genau diesen 5 Win64-PE-Dateien:
  - `TheForest.exe` — SHA-256 `2e93a06b8bd865d5aa0ee7257adc7cdfd3d3b8bd182584ef77d7df6bb936c943`
  - `TheForest_Data/Plugins/fmod.dll` — SHA-256 `76157845d72b2144c755f66c9359ba24a2f173e1518afac0d058626f70b6ec9a`
  - `TheForest_Data/Plugins/fmodstudio.dll` — SHA-256 `cf9bbdebab60ec6212d2222788c95e326d901c6dc47b106c4e63c5f9261ad3e5`
  - `TheForest_Data/Plugins/CSteamworks.dll` — SHA-256 `014b8d88f40584ec724c06abcdefcc40e81a4246da692a3468d7b6b6f243fc8f`
  - `TheForest_Data/Plugins/UnityImageNativePlugin.dll` — SHA-256 `061ba680e7c3e63fd9bf077e3e76c207dc3a8fb22b2365dcd3472bc67c52f051`
  *(Andere Versionen scheitern voraussichtlich an der Hash-Prüfung; `FORCE=1` nur setzen, wenn Lift-Einstellungen angepasst werden sollen.)*
- **Docker** (Linux, macOS oder Windows mit WSL2), **≥ 16 GB RAM**, **ca. 30 GB freier Speicher** und Internetzugang (Android SDK/NDK und gepinnte Drittanbieter-Quellen werden beim Build geladen).

## Build

### Option A: Clean-Room Lazy-JIT-APK (ohne Spieldateien baubar)

Lade die fertige `TheForest-Android-Lazy-0.2.4.apk` direkt aus den [GitHub Releases](https://github.com/zwaetschge/theforest-android/releases) oder baue sie selbst ganz ohne Spieldateien:

```sh
git clone https://github.com/zwaetschge/theforest-android.git
cd theforest-android
./build.sh --lazy
```

Ergebnis: `out/TheForest-Android-Lazy-0.2.4.apk` (ca. 9,4 MB, 100 % Clean-Room).

### Option B: Statische AOT-Rekompilierung (aus deiner eigenen PC-Version)

```sh
git clone https://github.com/zwaetschge/theforest-android.git
cd theforest-android
./build.sh "/pfad/zu/The Forest"
```

Ergebnis: `out/TheForest-Android-0.2.4.apk` (ca. 64 MB, nur für den Eigengebrauch).

Was `./build.sh` ausführt (in Docker über `docker/Dockerfile` und `tools/build.sh`):

1. Prüft die SHA-256-Prüfsummen aller fünf Win64-PE-Module deiner PC-Version.
2. Lädt die gepinnten Drittanbieter-Quellen (`tools/fetch_deps.sh`): `pcrecomp` (+ `tools/patches/pcrecomp-theforest.patch`), `dxvk-native` `native-1.9.2b`, `Unity-Technologies/mono` `unity-5.6-mbe` (+ `tools/patches/mono-unity56-android.patch`) und `SDL 3.2.12`.
3. Rebased die fünf PE-Module auf feste virtuelle Adressen (`tools/rebase.py`), katalogisiert `.pdata`, liftet alle 246.400 x86-64-Funktionen in 619 C-Dateien unter `gen/` (bleibt lokal) und wendet native ARM64-NEON-/Intrinsic-Hotpath-Patches an (`tools/patch_gen.py`).
4. Bereitet DXVK Native D3D11 für Android vor (`gfx/dxvk/prepare.py`) und kompiliert die internen Vulkan-1.1-Shader (`gfx/dxvk/shaders.py`).
5. Kreuzkompiliert Unity Mono 4.8 (Boehm GC) für `arm64-v8a` (`tools/build_mono_android.sh`) und baut die 13 Open-Source-Mono-4.8-BCL-DLLs (`tools/build_mono_bcl.sh`) in `assets/mono_bcl/`.
6. Kompiliert `libmain.so` (**614,5/619 Units = 99,3 %** mit `-O2 -march=armv8.2-a`, nur noch 4,5 Units mit `-O0` laut `config/o0_host.txt` + `0018`-Tail-Pragma) + `libSDL3.so` für `arm64-v8a` mit Android NDK `27.3.13750724`.
7. Baut und signiert `out/TheForest-Android-0.2.3.apk` per Gradle (erzeugt automatisch einen wiederverwendbaren Keystore in `work/release.keystore` oder nutzt `TF_KEYSTORE*`).

Wenig RAM? Mit `JOBS=4 ./build.sh ...` begrenzt du die parallelen Compiler-Jobs. Auf Linux ohne Docker genügen die Pakete aus `docker/Dockerfile` und direkt `sh tools/build.sh "/pfad/zu/The Forest"`.

## Installieren & Spielen

1. APK installieren: `adb install -r out/TheForest-Android-Lazy-0.2.4.apk` (oder deine selbst gebaute `out/TheForest-Android-0.2.4.apk`).
2. Eigene PC-Spieldaten importieren (ca. 1,99 GB: `TheForest.exe` und `TheForest_Data/`):
   - App starten und über **„Ordner wählen“** den Spielordner auswählen, **oder**
   - den Spielordner als ZIP/ZIP64 packen und über **„Datenpaket (ZIP) wählen“** entpacken (oder in `Android/obb/ch.plum.theforest/` ablegen, dann wird er beim nächsten Öffnen automatisch entpackt), **oder**
   - per USB/ADB nach `Android/data/ch.plum.theforest/files/game/` kopieren.
3. **„Spielen“** tippen. *(Beim ersten Start mit Lazy JIT werden die Funktionen bei Bedarf übersetzt und in `jit_cache/` gespeichert; ab dem zweiten Start werden sie sofort geladen.)*

### Steuerung & Optionen

- **Physischer Controller** (Handheld-Steuerung, Bluetooth, USB): direkter Android-Hardware-Gamepad-Treiber auf XInput-Slot 0 + virtuelles XInput-HID-Gerät für Unity-5.6-NGUI-Menüs (`A`/`B`/`Y`/`Start`, Sticks, D-Pad, Trigger); blendet das On-Screen-Pad bei erkanntem Controller automatisch aus.
- **On-Screen-Pad (`PadView`)**: linker Stick, `A`/`B`/`X`/`Y`, `LB`/`RB`/`LT`/`RT`, `LS`/`RS`, `Back`/`Start`, Wischen rechts dreht die Kamera, kurzes Tippen klickt im Menü, **`Pad` / `Pad ✕`** oben rechts blendet das Pad aus/ein.
- **Auflösung**: standardmäßig 1280 px Breite (`1280×720`, hardware-skaliert durch Android) für maximale Performance; im Launcher optional **„Volle Bildschirmauflösung“** aktivierbar.
- **Grafik-Preset**: beim Erststart (oder einmalig beim Update von `0.1.0`) wird automatisch ein scharfes Mobil-Grafik-Preset (`FullRes`-Texturen + `FXAA` + mobil optimierte Schatten/Physik) für 30–60 fps angewendet; alle Optionen bleiben im Spiel unter `OPTIONS → GRAPHICS` frei anpassbar, und der Launcher bietet zusätzlich einen 1-Tap-Button.
- **Spielstände, Einstellungen & Caches**: liegen unter `Android/data/ch.plum.theforest/files/user/` (`registry.dat`, `C/Users/Player/...`, `jit_cache/tfjit-v2-aarch64-*.bin`, `vk_pipeline.cache`, `app_process64.dxvk-cache`, `runtime.log`).

## Bekannte Einschränkungen

- **Multiplayer / Steamworks:** offline gestubbt (`runtime/src/steam.c`); alle Singleplayer-Modi laufen vollständig offline.
- **GPU-Abdeckung:** verifiziert auf **Qualcomm Adreno 710, Adreno 730 und Adreno 830**; Mali-/Xclipse-GPUs sind ungetestet.

## Lizenz

Der eigene Code in diesem Repository steht unter der **MIT-Lizenz** ([`LICENSE`](LICENSE)). Alle beim Build geladenen Drittanbieter-Komponenten stehen in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md). **The Forest**, dessen Code und Spieldaten sind nicht Bestandteil dieses Repositories und bleiben Eigentum von Endnight Games Ltd.
