# FFmpeg Licensing & Compliance Strategy

NOVA DUB plans to integrate **FFmpeg** in Phase 2 for audio extraction, time-stretching, multi-track mixing, subtitle embedding/burn-in, and 1080p/4K muxing.

## Default Profile: LGPL Compliant (`LGPL_COMPLIANT`)
- Uses FFmpeg built **without** `--enable-gpl` and **without** `--enable-nonfree`.
- Defaults video encoding to **`libopenh264`** (BSD-licensed OpenH264) or Android hardware `MediaCodec` encoders where appropriate.
- Audio encoding uses built-in **`aac`** or **`libopus`** (BSD-licensed).
- FFmpeg shared libraries (`.so`) are intended to be dynamically linked so users retain library replacement rights under LGPL v2.1+.
- `FfmpegCommandBuilder` enforces automatic fallback to `libopenh264` whenever `LGPL_COMPLIANT` is active.

## Optional Profile: GPL Build (`GPL_OPTIONAL`)
- Unlocks **`libx264`** and **`libx265`** software encoders.
- Only distribute binaries built with `libx264`/`libx265` if the entire distributed combined work complies with the **GNU GPL v2+/v3** license terms (including providing corresponding source code and license notices).

## Phase 1 Status
No native FFmpeg `.so` binaries are bundled in Phase 1. Only the pure Kotlin interface adapters and `FfmpegCommandBuilder` preview generator exist today.
