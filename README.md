# NOVA DUB — AI Video Dubbing Studio (Android Tablet · Phase 2)

**NOVA DUB** is a native Android tablet application that converts **English movies and short videos into Telugu (`te-IN`) dubbed videos** using free, open-source, local-first AI technologies.

> **Status: Phase 2 Implemented (Audio Extraction + Offline Whisper.cpp Speech Recognition)**
> Telugu translation (`IndicTrans2`), Telugu TTS, and FFmpeg rendering remain intentionally deferred until Phase 2 is approved. No AI output is faked and no large model weights are bundled in the APK.

---

## Working Features

### Phase 2 (New)
- **Real English Audio Extraction (`:core:media`):**
  - `AudioExtractionService` using Android `MediaExtractor` + `MediaCodec` (MP4 / MKV / MOV / WebM when supported by device codecs).
  - Streams arbitrary source sample rates & channel counts (mono, stereo, 5.1, 7.1; 16-bit & float PCM) through `AudioResampler` into **16 kHz, mono, signed 16-bit PCM WAV** via `WavFileWriter`.
  - Constant-memory streaming design (never loads entire movies into RAM), preserves source videos untouched, checks free disk space, supports cancellation & temp-file cleanup.
- **Real Offline Speech Recognition (`:core:whisper`):**
  - Native C/C++ integration with official **`ggml-org/whisper.cpp` (`v1.9.6`)** via Android NDK, CMake, and JNI (`nova_whisper_jni.cpp`).
  - Native `progress_callback` and `abort_callback` wired directly to Kotlin & WorkManager cancellation.
  - Chunked long-movie processing via `WavChunkReader` (60s windows, 2s overlap) + `SegmentChunkMerger` chronological overlap deduplication.
  - Background WorkManager execution (`TranscriptionWorker`) with duplicate-job prevention (`ExistingWorkPolicy.KEEP`) and Room persistence.
- **Whisper Model Manager:**
  - Verified open-source English GGML models (downloaded **only after explicit user confirmation**, stored in app-private storage):
    - **`tiny.en`** (`ggml-tiny.en.bin`, `74.1 MB`, MIT License, SHA-256 `921e4cf8686fdd993dcd081a5da5b6c365bfde1162e72b08d75ac75289920b1f`)
    - **`base.en`** (`ggml-base.en.bin`, `141.1 MB`, MIT License, SHA-256 `a03779c86df3323075f5e796cb2ce5029f00ec8869eee3fdfb897afe36c6d002`)
  - Live download progress, cancel, free-storage guard, SHA-256 integrity verification, model selection, and deletion.
- **Upgraded Transcript Editor:**
  - Inline **Extract Audio**, **Download Model**, **Transcribe English**, progress bar, **Cancel**, **Retry**.
  - Editable English dialogue, start/end timestamps, tap-to-play/seek in Media3, manual add, **Delete & Restore** (Recently Deleted panel), **SRT export**, and **JSON export** via SAF.

### Phase 1 (Preserved)
- All 12 responsive tablet screens (Studio Dark & High-Contrast Dark).
- Full Room project management (create, rename, duplicate metadata, delete, recovery).
- SAF video import & Android Media3 ExoPlayer preview.
- Language config, Voice Studio (natural Telugu presets — no voice cloning), Multi-Track Timeline, Export presets + LGPL/GPL `FfmpegCommandBuilder` preview.

## Permissions
- **`INTERNET` only** — used solely when the user explicitly confirms downloading a Whisper model in Model Manager. Transcription itself runs 100% offline. No `READ_EXTERNAL_STORAGE` required (uses SAF).

## Build & Test Instructions
```bash
# Optional: clone whisper.cpp v1.9.6 locally to skip CMake FetchContent download
git clone --depth 1 --branch v1.9.6 https://github.com/ggml-org/whisper.cpp.git /tmp/whisper.cpp

# Run unit tests across all testable modules
./gradlew :core:ai:test :core:data:testDebugUnitTest :core:media:testDebugUnitTest :core:whisper:testDebugUnitTest \
  -PWHISPER_CPP_SOURCE_DIR=/tmp/whisper.cpp

# Build debug APK (compiles native whisper.cpp for arm64-v8a, armeabi-v7a, x86_64)
./gradlew :app:assembleDebug -PWHISPER_CPP_SOURCE_DIR=/tmp/whisper.cpp
```
*(If `-PWHISPER_CPP_SOURCE_DIR` is omitted, CMake automatically fetches `ggml-org/whisper.cpp` tag `v1.9.6` via `FetchContent`.)*

## How to Download Models Inside the App
1. Install the APK on your Android tablet (Android 8.0+ / API 26+).
2. Open **Model Manager** from the left navigation rail.
3. Review free storage & RAM recommendations, tap **Download Whisper Model** on `tiny.en` (fast) or `base.en` (higher accuracy), and confirm the dialog.
4. Wait for download + automatic SHA-256 verification.
5. Open a project with an imported English video → **Dubbing Workspace** (or **Transcript Editor**) → **Extract Audio** → **Transcribe English**.
