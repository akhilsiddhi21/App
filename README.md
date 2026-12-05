# DFF Maker — GTA San Andreas Android Modding Pipeline

Convert a single car reference photograph into a game-ready **RenderWare DFF + TXD** mod pair (`0x1803FFFF`) optimized for **GTA San Andreas Android** (under 12k triangles, ≤512×512 power-of-two compressed textures, ≤5 materials, and valid GTA SA car frame hierarchy & wheel pivots).

---

## Architecture

```
┌──────────────────────────────┐        HTTPS / HTTP        ┌───────────────────────────────────────┐
│   Android App (Kotlin/Compose)│ ─────────────────────────▶ │  FastAPI Backend (Python + GPU)       │
│                              │  POST /generate (image)    │                                       │
│ • Android Photo Picker       │  GET  /status/{id}         │  1. TripoSR (Image → 3D .obj mesh)    │
│ • Vehicle Class (Car)        │  GET  /result/{id} (.zip)  │  2. Headless Blender (clean, <12k, UV)│
│ • Live 8-Stage Job Monitor   │                            │  3. Split parts + wheel pivots        │
│ • Validation & Warnings UI   │ ◀───────────────────────── │  4. Textures ≤512 POT + DXT/PVR       │
│ • /Download/DFFMaker/ Saver  │   <model>.dff + .txd       │  5. RW 0x1803FFFF DFF + TXD Writers   │
└──────────────────────────────┘                            │  6. Round-Trip Binary Validator       │
                                                            └───────────────────────────────────────┘
```

---

## Project Folder Structure

```text
.
├── README.md
├── app/                                      # Kotlin + Jetpack Compose Android Client
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/example/
│       │   ├── MainActivity.kt
│       │   ├── data/
│       │   │   ├── local/PreferencesRepository.kt
│       │   │   ├── model/DffModels.kt
│       │   │   ├── network/DffMakerRepository.kt
│       │   │   └── storage/DownloadSaver.kt   # Saves .dff & .txd to /Download/DFFMaker/
│       │   └── ui/
│       │       ├── DffMakerApp.kt
│       │       ├── components/ServerSettingsDialog.kt
│       │       ├── navigation/DffMakerRoutes.kt
│       │       ├── screens/
│       │       │   ├── ModStudioScreen.kt
│       │       │   ├── PipelineScreen.kt
│       │       │   └── ExportsScreen.kt
│       │       ├── theme/{Color,Theme,Type}.kt
│       │       └── viewmodel/DffMakerViewModel.kt
│       └── res/
└── backend/                                  # Python FastAPI + TripoSR + Blender Server
    ├── Dockerfile
    ├── README.md
    ├── requirements.txt
    ├── app/
    │   ├── config.py
    │   ├── main.py                           # POST /generate, GET /status/{id}, GET /result/{id}
    │   ├── models.py
    │   └── pipeline/
    │       ├── triposr_runner.py             # StabilityAI TripoSR + rembg foreground mask
    │       ├── blender_process.py            # Headless Blender clean, decimate, UV, part split
    │       ├── texture_processor.py          # POT <=512 resize, <=5 mats, DXT1/DXT5 & PVRTC4
    │       ├── rw_dff.py                     # RenderWare 0x1803FFFF DFF binary reader & writer
    │       ├── rw_txd.py                     # RenderWare 0x1803FFFF TXD binary reader & writer
    │       ├── validator.py                  # Triangle, frame, wheel pivot & texture validator
    │       └── orchestrator.py               # Background job queue & error tracking
    ├── scripts/create_template_dff.py        # Generates template_car.dff
    ├── templates/template_car.dff            # GTA SA car hierarchy & frame template
    └── tests/test_rw_pipeline.py
```

---

## GTA SA Frame Hierarchy & Mobile Constraints

- **RenderWare Version:** `0x1803FFFF` (RW 3.6.0.3 — GTA San Andreas)
- **Axes:** `Y` forward, `Z` up, `X` right
- **Triangle Budget:** `< 12,000` triangles across all atomics combined
- **Materials & Textures:** `≤ 5` materials, textures resized to power-of-two `≤ 512×512`, compressed as `DXT1`/`DXT5` (or `PVRTC4` when `PVRTexToolCLI` is installed) with mipmaps
- **Split Hierarchy (grounded in `backend/templates/template_car.dff`):**
  - `chassis_dummy` → `chassis`
  - `wheel_lf_dummy`, `wheel_rf_dummy`, `wheel_lb_dummy`, `wheel_rb_dummy` (pivots computed from wheel arch vertex clusters and symmetrized across axles)
  - `bonnet_dummy` (`bonnet_ok`, `bonnet_dam`)
  - `boot_dummy` (`boot_ok`, `boot_dam`)
  - `door_lf_dummy` (`door_lf_ok`, `door_lf_dam`)
  - `door_rf_dummy` (`door_rf_ok`, `door_rf_dam`)
  - `bumper_f_dummy` (`bumper_f_ok`, `bumper_f_dam`)
  - `bumper_r_dummy` (`bumper_r_ok`, `bumper_r_dam`)

You may replace `backend/templates/template_car.dff` with any stock GTA SA car DFF (e.g., `sultan.dff`, `elegy.dff`) to inherit its exact frame tree and default dummy positions.

---

## Quick Start

See [`backend/README.md`](backend/README.md) for step-by-step **local** and **cloud GPU** server setup instructions.

### Connecting the Android App
1. Start the backend server on port `8000`.
2. Open **DFF Maker** on Android and tap the **Server** icon in the top bar:
   - **Android Emulator on same machine:** use `http://10.0.2.2:8000` (default).
   - **Physical Android phone via USB:** run `adb reverse tcp:8000 tcp:8000` and use `http://127.0.0.1:8000`, or use your PC's LAN IP (`http://192.168.x.x:8000`).
   - **Cloud GPU:** enter your public HTTPS/HTTP proxy URL.
3. Tap **Save & Test** to confirm Blender, TripoSR, and `template_car.dff` are ready.
4. Pick a car photo, configure the model name, tap **Generate DFF + TXD**, inspect the validation report & warnings, and tap **Save to /Download/DFFMaker/**.
