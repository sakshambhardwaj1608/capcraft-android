# Changelog — CapCraft Pro

All changes preserve upstream [Concat](https://github.com/jub0t/concat) and [CapCraft for Android](https://github.com/bearcraft-studios/capcraft-android) AGPL-3.0-or-later licensing and attribution.

## 0.2.0-beta (`versionCode 20001` / `200012` for `arm64-v8a`) — Fork Release & CapCut-Alternative Upgrades

### Added
- **Official Fork & Direct APK Downloads**: Forked from `bearcraft-studios/capcraft-android` (`https://github.com/sakshambhardwaj1608/capcraft-android`) with full upstream attribution and GitHub Releases APK download links + Obtainium link in `README.md` and `AboutScreen`.
- **Live Custom ONNX Photo Runner** (`ai_studio.rs::run_custom_onnx_on_image` + `Run Photo` in `AiStudioScreen.kt`): Executes validated custom 4D FLOAT32 NCHW `.onnx` models offline (auto cutout mask with sigmoid detection OR RGB enhance/upscale), saves atomic PNGs to `Pictures/CapCraftPro`, unloads all other heavy AI models before loading, and drops the session immediately afterward.
- **Template Studio Expanded to 4 Offline Starter Packs** (`templates.rs`):
  1. **December 2026 Romantic Memories** (24 slots, 9:16, 30 fps)
  2. **Cinematic Travel Reel** (20 slots, 16:9, 30 fps)
  3. **Fast Beat-Sync Montage** (30 slots, 9:16, 60 fps)
  4. **Minimal Square Gallery** (20 slots, 1:1, 30 fps)
- **One-Tap Platform Export Presets** (`ExportSheet.kt`): **Reels 1080p**, **YT 60fps**, **4K**, and **WhatsApp (<16 MB dynamic bitrate auto-cap)**, gated by `MediaCodec`.
- **Automatic Export Codec Fallback** (`ExportScreen.kt`): Automatically retries with H.264 if an H.265 hardware export fails.
- **Beat-Sync Montage Builder & Direct Studio Shortcuts** (`EditorViewModel.kt`, `HomeScreen.kt`): 1-tap **Beat-Sync**, **Effects**, **Audio**, **Quick Export**, **Templates**, and **AI Studio** shortcuts.
- **Project JSON Backup & Restore** (`library.rs::export_project_backup` / `import_project_backup`, wired in `ProjectSheet` and `SettingsScreen.kt`).
- **Live Scrub Proxy Toggle** (`scrubs.rs::set_scrub_proxies_enabled`, wired directly to `AppSettings.backgroundScrubProxies`).
- **Host Unit Tests** (`tests.rs`): Tests for `native_device_info`, scrub toggle, 4 starter templates, 100-slot custom template builder, and project backup round-trip.

### Fixed
- **Template transitions JSON key**: Fixed `templates.rs` from `"transition"` to `"transitionIn"` so starter & custom template transitions deserialize and render correctly in `concat-project`.

## 0.1.0-beta (`versionCode 10001`) — CapCraft Pro Upgrade

### Added
- **Device Compatibility & Performance Detector**
  - Rust bridge (`src/crates/capcraft-android/src/device.rs`): exposes CPU arch, cores, SIMD features, total RAM, and 6 GB RAM tuning profile (`balanced`, 48 MB thumb budget, 0.75x preview scale, single concurrent AI model).
  - Kotlin detector (`engine/DeviceCapabilities.kt`): runtime detection of Android API, SoC, ABIs, RAM, storage (`StatFs`), OpenGL ES version, thermal status (`PowerManager`), and `MediaCodecList` encoder capability matrix for H.264/H.265 across 720p/1080p/2K/4K @ 24/30/60 FPS.
- **Performance & Memory Management (6 GB RAM target)**
  - `engine/PerformanceMonitor.kt`: adaptive preview scaling wired directly into `EditorScreen.kt` `Preview()`, thermal throttling guard, `onTrimMemory`/`onLowMemory` handling, explicit `unload()` added to `concat_host::Cutouts`, `Brushes`, and `Enhancers`.
  - Upgraded `ui/editor/Thumbs.kt`: RAM-aware memory LRU cache + bounded 128 MB JPEG disk cache under `cacheDir/thumbs/` with clear/trim controls.
  - `engine/AppSettings.kt`: persistent preferences for preview quality, default export format, AI provider, thermal guard, low-memory auto-trim, scrub proxies, and experimental flags.
- **Template Studio**
  - Rust bridge (`src/crates/capcraft-android/src/templates.rs`) wrapping `concat_host::templates` and `Command::FillSlot`.
  - Create custom templates (`9:16`, `16:9`, `1:1`) with 20–100 photo placeholders, transitions, filter layers, opening/closing titles, and optional music slot.
  - Built-in offline starter template: **"December 2026 Romantic Memories"** (24 photo slots, 9:16, soft-mix/blur-dissolve/heart/film-burn transitions, `concat.daydream` warm grade, opening/closing titles, music placeholder slot).
  - Duplicate, rename, delete, single-template portable JSON export/import, and full library backup/restore.
  - Live `MobileSession::fill_slot` and `EditorViewModel::replaceTemplateSlot` for replacing media without rebuilding the timeline.
  - Compose UI: `ui/templates/TemplateStudioScreen.kt`.
- **ONNX AI Studio**
  - Pure-Rust ONNX `ModelProto` protobuf parser & validator (`src/crates/concat-vision/src/inspect.rs`): inspects IR version, producer, opsets, input/output tensor names/dtypes/shapes, dynamic dimensions, operator histogram, initializer bytes, estimated peak RAM, and mobile accelerator friendliness (with unit tests verifying the bundled 462 KB `selfie-segmentation.onnx`).
  - Selectable execution providers (`CPU`, optional `XNNPACK`, opt-in Android `NNAPI` test mode) and real load + dummy forward-pass `Model::smoke_test` in `src/crates/concat-vision/src/runtime.rs`.
  - Rust bridge (`src/crates/capcraft-android/src/ai_studio.rs`): manages built-in (exact 462,352 bytes for `selfie-segmentation.onnx`), downloadable, and custom `.onnx` models with metadata registry, versioning, enable/disable, storage breakdown, smoke benchmarking, and safe session unloading.
  - Compose UI: `ui/ai/AiStudioScreen.kt`.
- **Documentation & Strategy**
  - Added `LIGHTWEIGHT_MODEL_STRATEGY.md` documenting exact audited model sizes, 6 GB RAM budget, failure-proofing architecture, execution provider rules, honest status matrix, and phased rollout plan.
- **Professional Export Engine**
  - `ui/editor/ExportSheet.kt`: real `MediaCodec` resolution/FPS gating and **H.264 / H.265 (HEVC)** codec selector.
  - `ui/export/ExportScreen.kt`: wires `exportHevc` to `ExportSettings` and integrates `engine/ExportRecovery.kt` to persist pending export jobs and clean up orphaned partial files on failure/cancel.
- **Dark-Themed Pro UI & Advanced Settings**
  - Renamed app to **CapCraft Pro** (`strings.xml`, `AboutScreen`).
  - Upgraded `HomeScreen.kt` to default dark theme and an ergonomic 5-tab bottom bar (**Home**, **Projects**, **Templates**, **AI Studio**, **Settings**) with quick-access shortcuts to Templates, AI Studio, AutoCut, Retouch, Photo/Audio Tools, Captions, Remove Background, and Speed.
  - Added `ui/settings/SettingsScreen.kt` with live hardware/MediaCodec report, preview & export defaults, storage management, custom font (`.ttf`/`.otf`) importer, custom `.cube` LUT filter importer, template backup/restore, performance toggles, experimental flags, licences, and About screen.

### Preserved Upstream Capabilities
- Multi-layer video timeline, trim/split/crop/rotate/merge, keyframes, speed curves, transitions, 80+ filters, effects, stickers, drawing, voiceovers, beat detection, auto-captions/SRT export, undo/redo, autosave, foreground export service, and AGPL-3.0-or-later licensing.
