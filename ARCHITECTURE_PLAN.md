# CapCraft Pro — Architecture Plan & Risk Analysis

## 1. Existing Repository Architecture (Verified)

The repository is a Rust workspace (`src/`) paired with a Kotlin / Jetpack Compose Android app (`src/crates/capcraft-android/android/`) bridged via **UniFFI `0.32.2`**.

| Module | Role |
|---|---|
| `src/crates/concat-core` | Core frame types, rationals, geometry |
| `src/crates/concat-media` | FFmpeg 8.1 static decode/encode, MediaCodec hardware decode, `ReaderPool` |
| `src/crates/concat-project` | Document model, undo/redo commands (`Command::FillSlot`, etc.), SRT I/O |
| `src/crates/concat-render` | Compositor, transitions, GPU (`wgpu`) backend |
| `src/crates/concat-export` | Timeline render/mix/mux exporter |
| `src/crates/concat-effects` | 80+ bundled filters, effects, transitions (`.cube` LUT import via `looks`) |
| `src/crates/concat-text` | Bundled fonts and title rendering |
| `src/crates/concat-speech` | Whisper.cpp, silero VAD, TTS |
| `src/crates/concat-vision` | ONNX Runtime (`ort = 2.0.0-rc.13`), bundled `selfie-segmentation.onnx`, cutout/brush/enhance |
| `src/crates/concat-host` | `Session`, `Monitor`, `Exporter`, `templates.rs`, `machine.rs`, `memory.rs`, `models.rs`, `scrub.rs` |
| `src/crates/capcraft-android` | UniFFI native bridge (`cdylib` + `lib`) and Android Compose application |

## 2. Key Compatibility Risks Identified

1. **Android 15 NNAPI Deprecation**: Upstream `concat-vision/src/runtime.rs` explicitly documents that NNAPI falls back to single-threaded `nnapi-reference` on modern devices (e.g. Galaxy S25 Ultra). **Mitigation**: Keep multi-threaded CPU EP as the safe default; expose NNAPI strictly behind an opt-in Experimental testing toggle with warnings.
2. **6 GB RAM Ceiling**: Upstream `Cutouts`, `Brushes`, and `Enhancers` held loaded ONNX sessions indefinitely once initialized. **Mitigation**: Added `unload()` methods across all three services, single-active-model guard before benchmarking, `onTrimMemory`/`onLowMemory` recovery, and RAM-aware thumbnail LRU budgets (24/48/64 MB) + bounded 128 MB disk cache.
3. **Unvalidated Custom ONNX Models**: Arbitrary `.onnx` models can have dynamic shapes, unsupported ops, custom domains, or multi-GB weight requirements. **Mitigation**: Implemented pure-Rust protobuf inspection (`concat-vision/src/inspect.rs`) and enforced validation before import plus opt-in `Model::smoke_test` with clamped dynamic dims.
4. **MediaCodec Export Promises**: Different ARM64 chipsets vary widely on H.265 and 2K/4K 60fps encoding support. **Mitigation**: `DeviceCapabilities` probes `MediaCodecList` directly and `ExportSheet` disables unsupported resolution/FPS/codec combinations honestly.
5. **XNNPACK Build Feature**: `ort` XNNPACK EP is not enabled unconditionally in all prebuilt binaries. **Mitigation**: Gated behind optional Cargo feature `xnnpack` in `concat-vision`, reporting clearly when CPU fallback is active.
6. **Build Toolchain**: `compileSdk 37`, `ndkVersion 29.0.14206865`, FFmpeg 8.1 static Android build, and `sherpa-onnx` runtime libs are required.
