# NOVA DUB — Architecture Overview (Phase 1)

NOVA DUB is a modular, local-first Android tablet application built with **Kotlin**, **Jetpack Compose**, **Android Media3**, **Storage Access Framework (SAF)**, **Room**, **WorkManager**, and **Coroutines**.

## Module Graph

```
:app
 ├── :core:designsystem   (Studio Dark theme, responsive reusable Compose components)
 ├── :core:media          (Media3 ExoPlayer controller, WorkManager health checks)
 ├── :core:data           (ProjectRepository, SettingsRepository, SafVideoImporter)
 │    ├── :core:database  (Room DB: projects, transcript_segments, voice_assignments)
 │    ├── :core:ai        (11 modular AI/media interfaces + FFmpegCommandBuilder + PipelineRegistry)
 │    └── :core:model     (Pure Kotlin domain models, enums, SRT formatter, StudioResult)
 └── :core:model
```

## Working Phase 1 Capabilities
- Full project CRUD (create, rename, duplicate metadata, delete with confirmation) backed by Room.
- Read-only video import via Android Storage Access Framework (`OpenDocument`) with persistable URI permissions and real metadata extraction (`MediaMetadataRetriever`).
- Project recovery detection & relinking (`MediaHealthCheckWorker` via WorkManager).
- Hardware-accelerated video preview & playback via Android Media3 ExoPlayer (play/pause, seek ±10s, scrubbing, playback speed, mute/unmute).
- All 12 responsive tablet screens (Navigation Rail in landscape/tablet, compact Bottom Bar on phones).
- Manual bilingual Transcript Editor persisted in Room with real `.SRT` export via SAF (`CreateDocument`).
- Natural Telugu character voice slot assignments persisted in Room (no voice cloning).
- Multi-track visual timeline synced to real video duration and persisted transcript segments.
- 1080p Full HD / 4K Ultra HD export presets + SAF output file picker + inspectable `FfmpegCommandBuilder` preview.
- Device storage / RAM / ABI diagnostics inside Model Manager.
- Privacy-first Settings (local default, explicit dual consent required for future optional cloud offload).

## Planned Phase 2 Modules (Interfaces Ready, No Fake AI)
| Stage | Interface | Planned Open-Source Engine |
|---|---|---|
| Audio Extraction | `AudioExtractor` | FFmpeg (LGPL default / GPL optional) |
| Speech Recognition (EN) | `SpeechRecognizer` | `whisper.cpp` (MIT) |
| Translation (EN → TE) | `Translator` | AI4Bharat `IndicTrans2` (MIT) |
| Speaker Diarization | `SpeakerDiarizer` | Lightweight ONNX candidate |
| Natural Telugu TTS | `TextToSpeechEngine` | AI4Bharat `IndicF5` / `Indic-Speak` (pending verification) |
| Audio Sync | `AudioSynchronizer` | FFmpeg `atempo` / rubberband |
| Audio Mixing | `AudioMixer` | FFmpeg filter graph |
| 1080p / 4K Render | `VideoRenderer` | FFmpeg native engine |
| Lip Sync (Optional) | `LipSynchronizer` | Future optional module |
| Cloud Offload (Optional) | `CloudProcessingGateway` | Consent-gated self-hosted / user-configured HTTPS |
