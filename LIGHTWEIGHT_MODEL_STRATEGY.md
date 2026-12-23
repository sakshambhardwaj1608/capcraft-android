# CapCraft Pro — Lightweight Model Strategy & System Design

Target baseline: **Android 15 · ARM64 (`arm64-v8a`) · 6 GB RAM · 128 GB Storage · Offline-first**

This document designs the complete lightweight AI & performance architecture directly from the verified source code of `capcraft-android` (`concat-vision`, `concat-speech`, `concat-host`, and `capcraft-android/android`).

---

## 1. Exact Audit of Current Models (From Source Code)

| Model | File | Exact / Listed Size | Location | Loaded By | Verdict for 6 GB RAM |
|---|---|---:|---|---|---|
| **MediaPipe Selfie Segmentation (256)** | `selfie-segmentation.onnx` | **462 KB** (`462,352` B) | Compiled into binary (`include_bytes!`) | `concat-vision` (`Segmenter`) | ✅ **Tier 0 — Always Safe / Default** |
| **Silero VAD v6.2.0** | `ggml-silero-v6.2.0.bin` | **885 KB** (`885,098` B) | Compiled into binary (`include_bytes!`) | `concat-speech` (`transcribe.rs`) | ✅ **Tier 0 — Always Safe** |
| **GTCRN Speech Denoiser** | `gtcrn_simple.onnx` | **536 KB** (`535,638` B) | Downloaded on demand | `capcraft-android/src/voice.rs` (via `sherpa-onnx`) | ✅ **Tier 0 — Ultra-light** |
| **Real-ESRGAN Compact x4v3** | `realesr-general-x4v3.onnx` | **4.87 MB** (`4,866,417` B) | Downloaded on demand | `concat-vision` (`Enhancer`) | ✅ **Tier 1 — Light & Recommended** |
| **RVM MobileNetV3 (fp32)** | `rvm-mobilenetv3.onnx` | **14.98 MB** (`14,975,696` B) | Downloaded on demand | `concat-vision` (`Segmenter`) | ✅ **Tier 1 — Light Portrait Matting** |
| **SlimSAM-77 (Encoder + Decoder)** | `slimsam-77-*.onnx` | **39.83 MB** (23.3 + 16.6 MB) | Downloaded on demand | `concat-vision` (`Brush`) | ⚠️ **Tier 2 — Heavy on RAM; unload after use** |
| **Whisper Tiny / Base** | `ggml-tiny*.bin` / `ggml-base*.bin` | **77.7 MB / 148.0 MB** | Downloaded on demand | `concat-speech` | ⚠️ **Tier 2 — Tiny default; Base optional** |
| **Whisper Small** | `ggml-small*.bin` | **487.6 MB** | Downloaded on demand | `concat-speech` | 🛑 **Tier 3 — Opt-in warning on 6 GB RAM** |
| **IS-Net General Object** | `isnet-general-use.onnx` | **178.65 MB** (`178,648,008` B) | Downloaded on demand | `concat-vision` (`Segmenter`) | 🛑 **Tier 3 — Too heavy for everyday 6 GB use** |

---

## 2. 6 GB RAM Memory Budget (System Design)

Android 15 itself + system services + launcher typically occupy **2.2–2.8 GB** on a 6 GB device, leaving roughly **3.2–3.8 GB total free** (and safe single-app RSS should stay well under **1.4–1.6 GB** to avoid LMK kills).

```
Total Device RAM: 6,144 MB
├── Android 15 OS + System UI + Background Apps   ~2,500 MB (reserved)
├── CapCraft Pro Safety Headroom                  ~2,000 MB (anti-LMK buffer)
└── CapCraft Pro Active Budget                    ~1,600 MB MAX
    ├── Rust Engine + FFmpeg + JNI + Compose UI     ~260 MB
    ├── ONNX Runtime Arena (SINGLE model max!)      ~350–650 MB (transient, unloaded after job!)
    ├── Decoded Video Frames / ReaderPool           ~250–350 MB
    ├── Thumbnail Memory LRU (Thumbs.kt)              48 MB (auto-trimmed to 35% / 0%)
    ├── Audio Waveform Cache (256 entries)             ~8 MB
    └── Preview Triple FrameBuffer (1080p cap)        ~24 MB (at 0.75x scale ≈ 13 MB)
```

### Core Rule: **Never Hold Two Heavy AI Models in RAM Simultaneously**
- Before loading ANY heavy AI model or running an `ai_studio::test_onnx_model`, call `unload_ai_models()` which drops `Cutouts` (`person`/`object`), `Brushes` (`brush` + `embeddings`), `Enhancers` (`model`), and calls `trim_memory()`.
- Video editing playback/scrubbing and AI inference must **never** fight for peak buffers: heavy AI runs frame-by-frame off the UI thread with `SingleFlight` locking (`concat_host::jobs::SingleFlight`).

---

## 3. Recommended Ultra-Lightweight Model Stack (Tiered)

To prevent crashes, lag, thermal throttling, or bloated APK size:

1. **Bundled in APK (Total < 1.4 MB of weights!)**
   - Keep only `selfie-segmentation.onnx` (**462 KB**) + `ggml-silero-v6.2.0.bin` (**885 KB**).
   - APK size stays dominated by native libs (`libcapcraft_android.so` 84 MB, `libonnxruntime.so` 21.7 MB, `libsherpa-onnx-c-api.so` 4.5 MB).
2. **Tier 1 On-Demand (Recommended for 6 GB phones, < 25 MB total)**
   - **Portrait Video Matting**: `rvm-mobilenetv3.onnx` (**15 MB** fp32; future upgrade path: fp16/int8 ~4–7 MB).
   - **Voice Isolation**: `gtcrn_simple.onnx` (**536 KB**).
   - **Super-Resolution / Enhance**: `realesr-general-x4v3.onnx` (**4.9 MB**; tile-based so peak activation RAM stays small even on 1080p).
   - **Background Removal fallback**: built-in `selfie-segmentation.onnx` (**462 KB**).
3. **Tier 2 Custom Lightweight Replacements (Recommended for AI Studio users)**
   - Replace `isnet-general-use.onnx` (**179 MB**) with **U2-Netp** (~4.7 MB) or **MODNet / BiRefNet-Lite quantized** (INT8/FP16, 15–30 MB) via AI Studio import.
   - Replace `whisper small` (**488 MB**) with **Whisper `tiny` / `tiny.en`** (**77.7 MB**) by default for Hindi/Hinglish/English fast captions on CPU.
   - For **Face Enhancement**: prefer compact quantized models (< 20 MB, 256×256 or 512×512 crop only, never full 1080p tensor).
   - For **Image Enhancement (Zero-DCE / MIRNet-lite)**: < 5 MB FP32/INT8 ONNX graphs work fast on ARM64 NEON CPU.
4. **Tier 3 Blocked / Warned**
   - Any model whose estimated RAM exceeds **1,024 MB** triggers a warning in `concat-vision/src/inspect.rs`.
   - Any model exceeding **2,500 MB** estimated RAM is **rejected as `incompatible`** before import.
   - Avoid multi-GB diffusion/generative models on 6 GB RAM phones.

---

## 4. Execution Provider Strategy (Android 15 ARM64)

| Provider | Status in CapCraft Pro | Reason (Verified in Source) |
|---|---|---|
| **CPU (multi-threaded NEON)** | ✅ **Default & Recommended** | Stable on all ARM64 phones; `runtime.rs` uses `available_parallelism().clamp(1, 8)`. |
| **XNNPACK** | ⚙️ **Feature-gated (`xnnpack`)** | Great speedup for FP32 conv/depthwise graphs once compiled into the ONNX Runtime `.so`; cleanly falls back to CPU if absent. |
| **NNAPI** | 🧪 **Experimental Test Only** | Deprecated in Android 15; upstream tested on Galaxy S25 Ultra and saw single-thread `nnapi-reference` fallback that ran slower than CPU. |

> **Important Build Note:** Today `libonnxruntime.so` comes from `sherpa-onnx-mobile.sh` / `ort` prebuilt binaries. Do NOT flip NNAPI on by default until benchmarked per-SoC inside AI Studio.

---

## 5. Failure-Proofing Architecture (So Nothing Breaks Mid-Edit)

```mermaid
flowchart TD
    A["User Picks Action / Custom .onnx"] --> B["inspect.rs (Pure Rust Protobuf Parser)"]
    B -->|"Malformed / Missing I/O / >2.5GB RAM"| C["Reject Safely Before Load"]
    B -->|"Valid (or Warnings)"| D["Check Free RAM + Thermal Status"]
    D -->|"Low RAM (<900MB) or Severe Heat"| E["Unload Idle AI + Trim Thumbs + Lower Preview Scale"]
    E --> F["SingleFlight Lock + Unload Previous AI Session"]
    D --> F
    F --> G["Run Smoke Test / Frame Job (CPU Default)"]
    G -->|"Error / Timeout"| H["Graceful Fallback + Error Toast (Project Untouched)"]
    G -->|"Success"| I["Save Output / Cache Mask + Drop Heavy Session"]
```

### Mandatory Safety Rules Built / Planned
1. **Atomic File Writes**: Registry, templates, downloads (`.part` rename), and project saves never corrupt state if the OS kills the app mid-write.
2. **Export Recovery**: `ExportRecovery.kt` records in-flight MP4 exports and deletes orphaned partial files on crash or cancel.
3. **Project Autosave**: `EditorScreen` saves project + cover on `ON_STOP` and schedules saves after every undoable engine command.
4. **Template Isolation**: Instantiating a template validates every JSON document through `concat_project::from_document` first and fills slots via atomic `Command::FillSlot` batch.
5. **Thumbnail Bounds**: `Thumbs.kt` caps RAM LRU dynamically (24 MB entry / 48 MB balanced 6 GB / 64 MB flagship) and caps JPEG disk cache at **128 MB** with automatic oldest-first eviction.
6. **Adaptive Preview Scale**: `EditorScreen.kt` applies `PerformanceMonitor.effectivePreviewScale(context)` (0.4x–1.0x) responding to `AppSettings.previewQuality`, free RAM (< 900 MB drops to 0.5x), and `PowerManager` thermal status.

---

## 6. Honest Feature Status Matrix (What Is Done vs Next Phase)

To avoid surprises or false claims, here is the exact state of commit on `feat/capcraft-pro`:

| Area | Status Today | What Remains for Next Iteration |
|---|---|---|
| Core Video/Audio Editor (timeline, trim, split, crop, rotate, keyframes, speed curves, effects, filters, transitions, stickers, voiceover, beats, SRT, undo/redo, autosave) | ✅ **Inherited & Working** (upstream engine + Compose UI) | On-device QA on Android 15 6 GB phone |
| Device & MediaCodec Capability Detector | ✅ **Implemented & Wired** | Add live refresh ticker option on Settings |
| Adaptive Preview Resolution & Thermal Guard | ✅ **Implemented & Wired** in `EditorScreen.kt` | Wire `AppSettings.backgroundScrubProxies` toggle directly into `scrubs.rs` |
| Thumbnail Disk Cache (128 MB bounded) + RAM LRU | ✅ **Implemented & Wired** | Add cache hit-rate metrics |
| Template Studio (9:16/16:9/1:1, 20–100 slots, import/export, backup/restore, duplicate/rename, live `FillSlot`, **December 2026 Romantic Memories** 24-slot template) | ✅ **Implemented & Wired** | Bundle optional royalty-free audio & auto-generated poster frame after first render |
| ONNX AI Studio (pure-Rust protobuf inspector, validator, tensor shapes, ops histogram, RAM estimate, versioning, enable/disable, storage UI, `smoke_test`, CPU/XNNPACK/NNAPI test, `unload_ai_models`) | ✅ **Implemented & Wired** | **Phase 2 AI Pipeline**: plug custom imported `.onnx` models directly into clip processing (`CustomModelRunner` with user-defined NCHW/NHWC normalization + pre/post-processor presets for enhancement, upscaling, and matting) |
| Professional Export Engine (MediaCodec-gated 720p/1080p/2K/4K, 24/30/60 FPS, H.264/H.265 selector, bitrate, cancel, foreground service, `ExportRecovery`) | ✅ **Implemented & Wired** | Add hardware-encoder retry fallback (HEVC → H.264 or 4K → 1080p) on mid-export codec error |
| UI Navigation | 5-tab dark bottom bar (**Home, Projects, Templates, AI Studio, Settings**) + Editor tools (**Effects, Audio, Export**) | Optionally add pinned quick-jump chips to jump straight from Home into Effects/Audio/Export |
| APKs Built Locally | ✅ Debug (141 MB) & Release (111 MB), `arm64-v8a`, 16 KB page-aligned | Production signing keystore (`CAPCRAFT_KEYSTORE`) + real-device smoke test |
| `concat-vision` Rust Tests | ✅ **58 passed, 0 failed** | Add automated host tests for `templates.rs`, `ai_studio.rs`, and `device.rs` + Android UI instrumentation tests |

---

## 7. Safe Next-Step Implementation Plan (Zero-Breakage Order)

1. **Test on your actual Android 15 (6 GB RAM) phone first** — install the Release APK, check **Settings → Device & Hardware Capabilities** to record real SoC, `MediaCodec` H.264/H.265 limits, and free RAM baseline.
2. **Benchmark Tier 1 models** in AI Studio (`realesr-general-x4v3.onnx` 4.9 MB, `rvm-mobilenetv3.onnx` 15 MB, plus any custom quantized < 20 MB `.onnx` you import). Record `load_ms` and `inference_ms` on CPU.
3. **Add `CustomModelRunner` presets** in `concat-vision` (only 3 safe presets first: `RGB NCHW [0..1] → mask`, `RGB NCHW [0..1] → RGB enhance`, `RGB NCHW [0..1] → 2x/4x tile upscale`) — reusing `enhance.rs`'s existing tiling engine so peak RAM stays flat.
4. **Wire `backgroundScrubProxies` toggle** into `scrubs.rs` and add automatic encoder fallback (e.g., HEVC failure → retry H.264).
5. **Enable GitHub Actions cloud builds** with your own release keystore secrets so every update compiles reliably even when editing from your phone.
6. **Add host unit tests** for `templates::ensure_starter_templates`, `templates::create_custom_template` (20 & 100 slots), `ai_studio::import_custom_onnx_model`, and `device::native_device_info`.
