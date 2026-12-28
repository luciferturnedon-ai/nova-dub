# NOVA DUB — AI Video Dubbing Studio (Android Tablet · Phase 1)

**NOVA DUB** is a native Android tablet application foundation designed to convert **English movies and short videos into Telugu (`te-IN`) dubbed videos** using free, open-source, privacy-first AI technologies.

> **Status: Phase 1 Foundation Complete (Stopped Before AI Model Integration)**
> No unverified AI models are downloaded or bundled, and no AI output is faked. All 11 AI/media pipeline modules are architected as clean, swappable interfaces inside `:core:ai`.

---

## Key Features (Working in Phase 1)

- **Studio Dark Tablet UI** (Jetpack Compose, responsive Navigation Rail for landscape/portrait tablets + Bottom Bar on compact phones)
- **All 12 Studio Screens**:
  1. Dashboard (KPI tiles, search/filter, recent projects, rename/duplicate/delete/preview)
  2. New Project Creation (format, English variant, Telugu dialogue register, 1080p/4K target, local/hybrid privacy mode, optional SAF video)
  3. Video Import & File Selection (Android Storage Access Framework `OpenDocument`, persistable read-only URI permission, real `MediaMetadataRetriever` metadata, recovery relink)
  4. Video Preview & Playback (Android Media3 ExoPlayer with seek ±10s, scrub bar, speed 0.75x–2.0x, mute toggle, stream inspector)
  5. Language Configuration (EN source dialect, TE register, pacing tolerance, subtitle toggle, persisted in Room)
  6. Dubbing Workspace (unified Media3 monitor, tool shortcuts, honest 13-stage pipeline readiness registry)
  7. Transcript Editor (manual bilingual EN/TE CRUD persisted in Room, tap-to-seek video, real `.SRT` export via SAF)
  8. Voice Studio (natural Telugu AI voice preset catalog — **no voice cloning**, speaker slot assignments, rate/gain/lock persisted in Room)
  9. Multi-Track Timeline (zoomable ruler, synced Media3 playhead, mute/lock controls, real video & transcript clip blocks)
  10. Export Settings & Progress (1080p Full HD / 4K Ultra HD presets, MP4/MKV, LGPL/GPL codec selection, mix sliders, SAF output picker, live `FfmpegCommandBuilder` preview)
  11. Model Manager (real tablet storage/RAM/CPU ABI diagnostics + planned open-source model catalog)
  12. Application Settings (local-first defaults, explicit dual cloud consent OFF by default, zero hardcoded API keys, FFmpeg license profile, high-contrast dark mode, cache clear)
- **Project Recovery & Source Preservation**: Original video files are never modified, moved, or deleted. `MediaHealthCheckWorker` (WorkManager) verifies persisted SAF URI access in the background.
- **Minimal Permissions**: Phase 1 declares **zero runtime permissions** (no `READ_EXTERNAL_STORAGE`, no `INTERNET`).

## Planned Open-Source AI Stack (Phase 2 — Pending Approval)

- **Speech Recognition (EN)**: `whisper.cpp` (MIT)
- **Translation (EN → TE)**: AI4Bharat `IndicTrans2` (MIT)
- **Natural Telugu TTS**: AI4Bharat `IndicF5` / `Indic-Speak` or another verified compatible open-source Telugu model (no voice cloning)
- **Media Processing**: FFmpeg (LGPL-compliant default / optional GPL build)

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/FFMPEG_LICENSING.md](docs/FFMPEG_LICENSING.md) for details.

---

## Build & Test Instructions

### Prerequisites
- Android Studio Ladybug / Koala or newer (or CLI with JDK 21 + Android SDK API 35)
- Android tablet or emulator running Android 8.0+ (API 26+)

### Run Unit Tests
```bash
./gradlew testDebugUnitTest :core:ai:test
```

### Build Debug APK
```bash
./gradlew assembleDebug
```
The compiled debug APK will be located at:
```
app/build/outputs/apk/debug/app-debug.apk
```

### Install on Connected Tablet via ADB
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Phase 1 Verification Notes
- Unit tests cover project CRUD, validation, recovery, duplication, language clamping, FFmpeg LGPL/GPL rules, consent-gated cloud adapter, voice lock preservation, honest `FEATURE_PLANNED` adapter stubs, and SRT export formatting.
- Zero hardcoded secrets, zero paid API requirements, zero fake AI processing.
