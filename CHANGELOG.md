# Changelog — CapCraft Pro

All changes preserve upstream [Concat](https://github.com/jub0t/concat) and [CapCraft for Android](https://github.com/bearcraft-studios/capcraft-android) AGPL-3.0-or-later licensing and attribution.

## 0.10.0-beta (`versionCode 100001` / `1000012` for `arm64-v8a`) — Bug Audit, In-App Auto-Updater & Phase G (Smart Reframe + Subtitle Studio)

### Added
- **Play-Store-Style In-App Auto-Updater** (`engine/AppUpdaterLogic.kt`, `engine/AppUpdater.kt`, `ui/settings/AppUpdateUi.kt`, `ui/home/HomeScreen.kt`, `ui/settings/SettingsScreen.kt`):
  - Queries GitHub Releases (`/releases?per_page=15`, avoiding `/releases/latest` 404s on `-beta` prereleases) silently every 6 hours on launch and on demand via **Settings → App Updates → Check for Updates**.
  - Surfaces an **Update Available** banner above the Home bottom bar plus a fullscreen Compose `Dialog` (`AppUpdateDialog`) showing installed vs. new version, APK size, release notes, live download progress, SHA-256 verification status (`SHA256SUMS.txt`), and signing-key compatibility check.
  - Enforces HTTPS-only downloads (including post-redirect protocol check), 250 MB safety cap, partial-file cleanup on error/cancel, `REQUEST_INSTALL_PACKAGES` permission prompt, and official Android Package Installer launch via `FileProvider` (`cache-path` `updates/`).
  - Updated `.github/workflows/build-and-publish-apk.yml` to trigger automatically on `v*` tag pushes, optionally decode persistent `CAPCRAFT_KEYSTORE_BASE64` secrets (`CAPCRAFT_KEYSTORE_PASSWORD`, `CAPCRAFT_KEY_ALIAS`, `CAPCRAFT_KEY_PASSWORD`) so future updates install in-place without uninstalling, and clean up the temporary keystore via `trap ... EXIT`.
- **Phase G — Smart Reframe Studio** (`ui/editor/panels/SmartReframeLogic.kt`, `SmartReframePanel.kt`):
  - 3 tabs (**Ratio & Guide**, **Fill & Focus**, **AI Track**) supporting `9:16`, `16:9`, `1:1`, `4:5`, `3:4`, `4:3`, `21:9`, and clamped even custom dimensions (`320..4096`), live safe-area guide preview canvas (Reels/Shorts, Portrait feed, Square, Broadcast 90%), **Fill / Crop** (with edge-safe Center/Upper/Lower/Left/Right focus anchors), **Fit + Blur BG** (`level 1..4`), **Fit + Black**, manual Zoom/Pan sliders, Track Lock guarding, single/all-main apply, and shortcut to AI person-tracking `AutoReframe`.
- **Phase G — Subtitle Studio** (`ui/editor/panels/SubtitleStudioLogic.kt`, `SubtitleStudioPanel.kt`):
  - 4 tabs (**Templates**, **Karaoke**, **Position**, **Export**) with 7 caption presets including **Hindi Clean** and **Hindi Gold** using the embedded `Noto Sans Devanagari` font, timing-conserving **Karaoke Word-Chunk Splitter** (1 undo step via gesture-grouped splits), `[Speaker]` label prefix/strip helper, Reels-safe/lower-third/center/top vertical placement presets, and UTF-8 `.srt` / `.vtt` export via Android `CreateDocument`.
- **Tests & Navigation**: Wired `Panel.SmartReframe` and `Panel.SubtitleStudio` into `EditorViewModel.kt`, `PanelHost.kt`, and `Dock.kt` (root dock, video/image clip bar, captions group, caption clip bar). Added `AppUpdaterLogicTest.kt` (3 tests) and `PhaseGStudioTest.kt` (6 tests). Total JUnit 4 suite: **68/68 passed**.

### Fixed
- **Editor `fillAll(true)` No-Op Bug** (`ui/editor/EditorViewModel.kt`): Both `fill = true` and `fill = false` previously sent `scale = 1.0`; now computes real cover scale via `SmartReframeLogic.coverScaleFor`.
- **AppUpdateDialog Layout Bug** (`ui/settings/AppUpdateUi.kt`): Wrapped modal in Compose `Dialog` (`usePlatformDefaultWidth = false`) so it renders properly fullscreen from both `SettingsScreen` (previously trapped inside `GroupCard`) and `HomeScreen`.
- **Updater Thread Safety & Truthful Verification** (`engine/AppUpdater.kt`): Throttled `downloadProgress` writes onto `Dispatchers.Main`, deleted `.part` files on failure/cancel, verified redirected URL stays HTTPS, and added `sha256Verified` state so UI never claims verification when `SHA256SUMS.txt` is unavailable.
- **README Broken Prerelease Link** (`README.md`): Changed `/releases/latest` (404 on `-beta` prereleases) to `/releases`.
- **Prior Audit Fixes** (included in this release): Removed `!!` assertions in `AiDirectorLogic.kt`; applied resized `TimelineView` immediately in `AutoReframe.kt`; returned `Boolean` from `savePngToGallery` in `AiStudioScreen.kt`.

## 0.9.1-beta (`versionCode 90101` / `901012` for `arm64-v8a`) — Hotfix: ONNX Dynamic RAM Estimate & Native Photo Runners

### Fixed
- **False `299839 MB` RAM Ceiling Error on Dynamic-Shape Models** (`src/crates/concat-vision/src/inspect.rs`):
  - Dynamic dimensions were previously all replaced with `256`, turning 4D dynamic tensors (`[batch, channels, height, width]`) on `RVM MobileNetV3` into `256^4 × 4 B ≈ 17 GB` per tensor (~300 GB total).
  - Now assigns realistic per-axis mobile placeholders (`batch = 1`, `channels = 4` or `16` for recurrent state maps `r1..r4`, `H/W = 256`, `1D = 1`), keeping RVM MobileNetV3 well within the 6 GB RAM budget. Added unit test `rvm_style_all_dynamic_4d_tensors_stay_within_mobile_ram_budget`.
- **Native Photo Runners for Built-In Engine Models** (`src/crates/capcraft-android/src/ai_studio.rs`):
  - `run_custom_onnx_on_image` now routes `engine.rvm-mobilenetv3`, `engine.isnet-1024`, `builtin.selfie-256`, and `engine.realesr-general-x4v3` directly to native `concat_vision::Segmenter` / `Enhancer` pipelines instead of the generic 1-input `[1, 3, H, W]` custom runner, and reports clear guidance for paired SlimSAM brush models.
- **RVM Smoke Test Support** (`src/crates/concat-vision/src/runtime.rs`):
  - Feeds `[1, 1, 1, 1]` zero tensors for RVM recurrent states `r1i..r4i` and `1.0` for `downsample_ratio` instead of `0.0`.
- **UI Polish** (`ui/ai/AiStudioScreen.kt`):
  - Hides `Run Photo` on paired `engine.slimsam-*` cards (which run inside Editor → Remove BG → Smart Brush).

## 0.9.0-beta (`versionCode 90001` / `900012` for `arm64-v8a`) — Android-Only Phase F: AI Object Tracking QA & Offline Media Intelligence

### Added
- **Offline Media Intelligence & Tracking QA Logic** (`ui/editor/panels/MediaIntelligenceLogic.kt`):
  - Pure-Kotlin on-device CV over downsampled `64×36` thumbnail buffers (zero cloud uploads, minimal RAM): Rec.709 exposure/brightness (`Dark`/`Balanced`/`Overexposed`), 3×3 discrete Laplacian variance sharpness (`Blurry`/`Soft`/`Sharp`), dynamic range contrast, warm/neutral/cool temperature label, head-vs-tail motion & scene-cut delta (MAD), 64-bit perceptual `dHash` + Hamming distance duplicate clustering, smart best-shot ranking, and alternating warm/cool visual-energy ordering.
  - Tracking path analyzer over real `(offsetX, offsetY)` keyframes: stability score (`0..100`), span coverage, jump-spike detection (`TRACK_JUMP_SPIKE_THRESHOLD = 0.16`), and single-undo-step 3-point moving-average smoothing batch builder.
- **Media Intelligence Compose Panel** (`ui/editor/panels/MediaIntelligencePanel.kt`):
  - 4 tabs (**Quality**, **Search**, **Track QA** with 2D path canvas highlighting spike dots + Smooth Track / Clear Path / Re-Track / Camera Track / Manual Keys shortcuts, and **Story**).
  - Reuses existing `Thumbs.still` thumbnails (`cutFrame`) — never decodes full-resolution videos into memory.
  - Explicitly discloses classical local CV scope (face/person neural detection requires a compatible local ONNX model in AI Studio).
- **Navigation & Tests**: Wired `Panel.MediaIntel` into `EditorViewModel.kt`, `PanelHost.kt`, and `Dock.kt` (root dock + video/overlay clip bar). Added `PhaseFMediaIntelTest.kt` (6/6 passed). Total JUnit 4 suite: **59/59 passed**.

## 0.8.0-beta (`versionCode 80001` / `800012` for `arm64-v8a`) — Android-Only Phase E: AI Director, Edit by Text & Direct Hugging Face Model Downloads

### Added
- **In-App Engine Model Download + Verified Hugging Face Links** (`src/crates/capcraft-android/src/ai_studio.rs`, `ui/ai/ModelDownloadCatalog.kt`, `ui/ai/AiStudioScreen.kt`):
  - Added Rust UniFFI `ModelDownloadListener`, `download_engine_model`, `cancel_engine_model_download`, and `delete_engine_model` reusing `concat_host::models::fetch` (HTTP Range `.part` resume, upstream + `hf-mirror.com` fallback, strict SHA-256 verification before atomic rename into `<app data>/cutout-models/`).
  - Upgraded `ModelCard` with live progress bar + **Download / Cancel / Delete** controls, plus **Open HF / Open GitHub** and **Copy URL** buttons for all 5 downloadable engine models.
  - Added **Hugging Face Model Links** sheet featuring 7 verified repos (`CoderViking/realesr-general-x4v3-onnx`, `Xenova/modnet`, `Xenova/slimsam-77-uniform`, `Heliosoph/realesrgan-onnx`, `smile-forge/real-esrgan-gfpgan-onnx`, `briaai/RMBG-1.4` with explicit non-commercial license notice, and `ggerganov/whisper.cpp`), explaining one-tap Download vs `+ .onnx` Import.
- **AI Director & Edit by Text** (`ui/editor/panels/AiDirectorLogic.kt`, `AiDirectorPanel.kt`):
  - 3-tab panel (**Edit by Text**, **AI Director**, **History**) accessible from both the root editor dock and video clip bar (`Panel.AiDirector`).
  - **10 creative directions**: `Cinematic`, `Romantic`, `Documentary`, `Minimal`, `Fast-Paced`, `Commercial`, `Travel`, `Wedding`, `Social Media`, `Music Video`.
  - **Offline Rule Planner** (English/Hinglish/Hindi keywords: grade, motion, `concat.dissolve`/`blur-dissolve`/`fade-black` transitions, slow-mo/speed-up, match color, music auto-ducking, silence removal, 9:16/16:9/1:1 canvas switch, editable Hindi/English title).
  - **Optional BYOK Cloud AI planner** routed via `AiStudioManager` with strict allowlist JSON validation (`ALLOWED_OPS`, `ALLOWED_PATCH_KEYS`, `ALLOWED_KEY_PROPS`, `ALLOWED_TRANSITIONS`, `MAX_OPS_PER_PLAN = 120`, zero arbitrary code, locked tracks skipped).
  - Mandatory step-by-step **Preview & Approval** view before executing `applyBatch` or session actions, plus session History and one-tap **Undo Last Edit**.
- **Tests**: Added `PhaseEAiDirectorTest.kt` (5/5 passed). Total JUnit 4 suite: **53/53 passed**.

### Fixed
- `PhaseEAiDirectorTest` caught `AiDirectorLogic` auto-ducking selecting the active video clip (`v1`) instead of the actual `audio` music track (`m1`). Fixed to prefer `kind == "audio"` tracks first.

## 0.7.0-beta (`versionCode 70001` / `700012` for `arm64-v8a`) — Android-Only Phase D: VFX & Compositing Studio

### Added
- **VFX Stack Logic** (`ui/editor/panels/VfxStudioLogic.kt`):
  - Full pure-Kotlin model matching `concat-project` `AppliedFilter` (`id`, `params`, `enabled` bypass, verbatim `keys` JSON preservation across toggle, reorder, duplicate, and remove).
  - Curated catalog of **16 verified non-transition `kind = "effect"` packages** (`Gaussian Blur`, `Motion Blur`, `Zoom Blur`, `Glow`, `Bloom Pulse`, `Light Leak`, `Film Grain`, `Vignette`, `Old Film`, `Chromatic Aberration`, `Glitch`, `Neon Edges`, `Sharpen`, `Chroma Key`, `Luma Key`, `Feather Edge`) — excludes transition-only packages (`film-burn`, `light-leak-flash`, `glitch-warp`).
  - All 14 engine-supported blend modes (`normal` through `exclusion`).
- **VFX & Compositing Compose Panel** (`ui/editor/panels/VfxStudioPanel.kt`):
  - 4 tabs (**Stack**, **Add FX**, **Keying**, **Composite**) inside a bounded scrollable `PanelFrame`.
  - **Stack**: real `ON/OFF` non-destructive bypass (`AppliedFilter.enabled`), `▲/▼` reorder, `Copy` (duplicate preserving params & animated keys), `Reset` (restores catalog defaults & clears keys), `✕` remove, `Clear All FX`, and Track Lock guarding.
  - **Add FX**: category filters (`All`, `Blur`, `Light`, `Texture`, `Distort`, `Keying`), quick `+ Adjustment Layer` / `+ Blur Layer`, and shortcut to the full 250+ library.
  - **Keying**: inline **Luma Key** (threshold, softness, invert shadows vs highlights), **Chroma Key** (similarity, softness, spill suppression + frame color picker), **Feather Edge**, and AI background removal shortcut.
  - **Composite**: 14 blend modes, opacity slider, shape/invert mask + animate mask shortcuts, layer order, effect reach (`Main video` vs `All videos`), and explicit note that track mattes / node-graph compositing are not yet supported on mobile.
- **Navigation**: Added `Panel.VfxStudio` in `EditorViewModel.kt`, `PanelHost.kt`, and `Dock.kt` (video/image/overlay clips plus filter/effect timeline layers).
- **Tests**: Added `PhaseDVfxTest.kt` (5/5 passed). Total JUnit 4 suite: **48/48 passed**.

## 0.6.0-beta (`versionCode 60001` / `600012` for `arm64-v8a`) — Android-Only Phase C: Color & Audio Studio

### Added
- **Color Studio** (`ui/editor/panels/ColorStudioLogic.kt`, `ColorStudioPanel.kt`):
  - 5-tab workspace (**Presets**, **Tone**, **Wheels**, **HSL**, **Curves**) targeting verified `concat.adjust` (13 tone/color/detail knobs, lift/gamma/gain color wheels, luma/RGB curves) and `capcraft.adjust-plus` (8-band HSL).
  - Reuses existing `WheelsSheet`, `HslSheet`, and `GraphsSheet` from `AdjustSheets.kt` with zero duplication.
  - 8 one-tap color presets (`Neutral Reset`, `Teal & Orange`, `Golden Hour`, `Wedding Dream`, `Moody Drama`, `Classic Film`, `Crisp Daylight`, `Clean Noir`), non-destructive Before/After toggle, local 16×16 mean-RGB **Auto Balance** (offline, no cloud upload), cross-clip **Copy / Paste / Match All** grade (`ColorGradeClipboard` + single undoable `applyBatch`), shortcut to imported `.cube` LUTs/filters, and Track Lock guarding.
  - Explicit SDR pipeline notice (`8-bit Rec.709`; HDR editing/export not yet active on mobile).
- **Audio Studio** (`ui/editor/panels/AudioStudioLogic.kt`, `AudioStudioPanel.kt`):
  - 3-tab workspace (**Clean & Master**, **Tone & EQ**, **Auto-Duck**) backed by 8 verified FFmpeg filter packages (`concat.loudness`, `concat.denoise`, `concat.enhance-voice`, `concat.bass`, `concat.treble`, `capcraft.sub-boost`, `capcraft.crisp`, `capcraft.broadcast`).
  - 5 one-tap mastering presets (`Clean Podcast`, `YouTube Crisp`, `Reels Punch`, `Warm Music Bed`, `Clear Studio FX`) preserving unrelated voice-character FX and ordering `concat.loudness` last after cleanup/EQ.
  - Wires existing Rust `session.matchLoudness(clip.id, true)` and `session.removePauses(600_000L, emptyList())`.
  - Undoable **Auto-Ducking** generating smooth `setClipKey("volume")` ramp keyframes under overlapping audible clips on other unmuted tracks (merges gaps ≤600 ms).
  - Shortcuts to `Volume`, `Fade`, `Voiceover`, `Voice Filters`, and `Isolate Voice`.
- **Navigation**: Added `Panel.ColorStudio` and `Panel.AudioStudio` in `EditorViewModel.kt`, `PanelHost.kt`, and `Dock.kt` (video/image/overlay and audio clip bars).
- **Tests**: Added `PhaseCStudioTest.kt` (4/4 passed). Total JUnit 4 suite: **43/43 passed**.

### Fixed
- Kept `concat.loudness` strictly last in FFmpeg filter chains in both `AudioStudioLogic.upsertEffectJson` and `applyPresetFiltersJson` (caught by `PhaseCStudioTest`).
- Ignored muted tracks when collecting Auto-Duck overlap ranges and guarded Color Studio preset taps on locked tracks before clearing `beforeBackup` or replacing the lock toast.

## 0.5.0-beta (`versionCode 50001` / `500012` for `arm64-v8a`) — Android-Only Phase B: Keyframe & Motion Studio

### Added
- **Motion Studio Logic & Presets** (`ui/editor/panels/MotionStudioLogic.kt`):
  - Covers all **13 real engine `KeyProperty` values** (`scale`, `offsetX`, `offsetY`, `rotation`, `opacity`, `volume`, `maskX`, `maskY`, `maskWidth`, `maskHeight`, `maskRotation`, `maskRoundness`, `maskFeather`).
  - Pure cubic-Bezier curve solver & property interpolation matching `concat-project` `KeyEase` `[x1, y1, x2, y2]` (supports legacy `"in"`, `"out"`, `"inOut"` string eases).
  - **10 real undoable Motion Presets** (`Ken Burns In`, `Ken Burns Out`, `Pan L → R`, `Pan R → L`, `Cinematic Drift`, `Punch Pop`, `Tilt & Zoom`, `2D Parallax`, `Fade In / Out`, `Audio Swell`) emitted via `applyBatch`.
  - Cross-clip **Copy Pose / Paste Pose / Duplicate +15% / Align Evenly** keyframe builders (`MotionClipboard`).
- **Motion Studio Compose Panel** (`ui/editor/panels/MotionStudioPanel.kt`):
  - 4 tabs (**Keys**, **Presets**, **Path & Curve**, **Masks**) with live 2D `(offsetX, offsetY)` Motion Path preview canvas, easing preset strip, direct jump to custom Bezier `GraphsPanel`, and honest Track Lock guarding + explicit note that 3D camera / parent-child rigs are not supported by the current engine.
  - Wired into `PanelHost`, `EditorViewModel`, `GraphsPanel`, and `Dock` (video/image/overlay, sticker, audio, and text/shape clips).
- **Tests**: Added `MotionStudioLogicTest.kt` (4/4 passed). Total JUnit 4 suite: **39/39 passed**.

### Fixed
- Removed unused `!!` compiler warning in `ecosystem/PackageArchive.kt:276`.

## 0.4.0-beta (`versionCode 40001` / `400012` for `arm64-v8a`) — Android-Only Phase A: Professional Timeline & Project Stability

### Added
- **Android-Only Master Roadmap** ([ANDROID_ROADMAP.md](ANDROID_ROADMAP.md)): Aligns Phases A–I exclusively to Android smartphones and tablets (no desktop frontend work), reusing existing Rust/Kotlin systems.
- **Rust Project Stability & Integrity Bridge** (`src/crates/capcraft-android/src/stability.rs`):
  - Manifest-only version snapshots (`create_project_snapshot`, `list_project_snapshots`, `restore_project_snapshot`, `delete_project_snapshot`, max 15 retained) — never duplicates multi-GB source videos.
  - Automatic `"Before Restore"` and `"Before Relink"` safety snapshots + `concat_project::from_document` validation before overwriting `concat.json`.
  - Integrity checker (`check_project_integrity`): schema check, invalid clip detection, missing media listing, orphaned `.part.` temp count, and storage breakdown.
  - Missing media relinker (`relink_project_media`) validated through `concat_host::media::probe`.
  - Safe cache cleaner (`clean_project_cache`): removes disposable caches and broken `.part.` files while strictly preserving `reverse-`, `enhance-`, and `stabilize-` clips and never touching user media.
- **Timeline Pro Controls & UI** (`ui/editor/TimelineProLogic.kt`, `TimelineProSheet.kt`, `EditorViewModel.kt`, `EditorScreen.kt`):
  - Frame-by-frame playhead stepping (`◀` / `▶` in `PlayBar`) with exact `fpsNum/fpsDen` math (`24`/`30`/`29.97`/`60` fps).
  - Persistent undoable Timeline Markers (`capcraftMarkers`): add at playhead, prev/next jump, delete.
  - Track Manager sheet: **Mute**, **Hide/Show**, **Solo** (batched undoable `setTrackFlag`), **Lock** (`capcraftLockedTracks`, guarded on clip edits in `EditorViewModel.patch`), **Rename** (`capcraftTrackNames`), and RAM-aware active track budget notice.
  - Live **Clip Search** across all tracks (name/text/kind) with tap-to-seek & select.
  - **Compact / Expanded Timeline** toggle (`40%` ↔ `56%` height) and **Snap ON/OFF** toggle.
  - Human-readable Undo/Redo labels in `history.rs` (`Marker`, `Track lock`, `Track name`).
- **Creator Ecosystem Phase 0–1 Foundation** (from `c127054`): `ECOSYSTEM_AUDIT.md`, deterministic `.ccpkg` archive security core (`PackageArchive.kt`), `AssetRegistry.kt`, `SchemaMigration.kt`, declarative `PluginValidator.kt`, SDK docs & real SHA-256 sample plugins.
- **Automated Tests**: Added `PhaseATimelineTest.kt` (5/5 passed) + `stability.rs` unit tests (source included; Rust host test runner not invoked on this Android-only cross-compile target). Total JUnit 4 suite: **35/35 passed**.

## 0.3.0-beta (`versionCode 30001` / `300012` for `arm64-v8a`) — AI Studio & Multi-Provider BYOK Integration

### Added
- **Multi-Provider AI API Manager** (`ai/providers/AIProvider.kt`, `OpenAiCompatibleAdapter.kt`, `GeminiProvider.kt`):
  - Modular `AIProvider` interface (`connect`, `disconnect`, `validateApiKey`, `getAvailableModels`, `generateText`, `analyzeImage`, `checkUsage`, `getProviderStatus`) with zero extra Maven dependencies (`HttpURLConnection`, pure-Kotlin RFC 8259 `JsonCodec`, `kotlinx.coroutines`).
  - **Google Gemini API (`v1beta`)**: Header-based `x-goog-api-key` auth (never in URL), dynamic model discovery, flags deprecated models (`gemini-2.5-*`, `gemini-3.5-flash`, `gemini-4-argon`), excludes paid-only models (`gemini-4-carbon`, image/video models) from auto-routing, multimodal `inline_data` vision support, honest `"Usage unavailable"` quota reporting.
  - **Groq API**, **NVIDIA NIM API Catalog**, and **Cloudflare Workers AI**: Shared `OpenAiCompatibleAdapter` with dynamic model listing (including Cloudflare `/ai/models/search` with Account ID), live `x-ratelimit-*` header parsing where exposed, vision capability detection, and automatic fallback retry without `response_format` when rejected with HTTP 400.
- **Secure BYOK & Android Keystore Storage** (`ai/CredentialStore.kt`):
  - AES-256-GCM encryption via `AndroidKeyStore` (random 12-byte IV, private `SharedPreferences`), UI masking (`CredentialValidator.maskKey`), format validation, zero hardcoded/committed/logged keys, and direct-mobile vs backend-proxy security disclosure.
- **Intelligent AI Router** (`ai/AiRouter.kt`):
  - Capability-aware routing (`TEXT`, `VISION`, `STRUCTURED_JSON`), strict free-tier enforcement (never silently switches to paid-only models), offline/cloud-disabled guards, explicit image-upload consent enforcement, bounded exponential backoff retries (`maxRetries = 2`, respects `Retry-After`), user-configurable fallback chain, real discovery error propagation, and `Semaphore(2)` concurrency cap.
- **12 AI Studio Creator Tools + Local ONNX Engine** (`ui/ai/AiStudioScreen.kt`, `AiToolScreens.kt`, `AiSettingsAndUsage.kt`, `AiComponents.kt`):
  - All 9 requested screens: AI Studio Home, AI Chat Assistant, Reference Image Analyzer (with resized JPEG ≤~450 KB, EXIF fix, temp cleanup, and explicit consent modal), Caption/Hashtag/Script/Video Ideas/Editing Suggestions/Music & Beat/Prompt/Translation/Social Description tools (English, Hindi, Hinglish, Auto-match), AI Template Generator, Provider Settings, AI Usage Dashboard, and Saved AI Results — alongside the preserved offline **Local ONNX Engine**.
- **Strict AI-to-Template JSON v1 Engine** (`ai/TemplateSchemaEngine.kt`):
  - Allowlists only verified CapCraft transitions (16) and filters (9) from `concat-effects`, sanitizes strings (strips control chars & `<script>` tags), enforces 1–100 placeholders and valid aspect ratios/durations/FPS/resolutions, rejects malformed JSON and unsupported effects, previews before importing, and requires explicit user approval before writing to Rust `importTemplateBundle()` (which re-validates via `concat_project::from_document`).
- **Offline-First Storage & Network Detection** (`ai/AiStorage.kt`, `ai/HttpClient.kt`, `ACCESS_NETWORK_STATE`):
  - Persistent usage metrics clearly separating **Provider-reported**, **Locally estimated**, and **Usage unavailable**, bounded error & fallback histories, master **Disable Cloud AI** switch, and offline Saved AI Results CRUD + search.
- **JUnit 4 Test Suite** (`app/src/test/.../ai/`): 21 unit tests covering provider adapters, header auth, rate-limit parsing, fallback/backoff/quota-exhaustion/cancellation, AES-GCM envelope + tamper rejection, image policy, template JSON validation/sanitization, and offline storage persistence.

### Fixed
- **HomeScreen 5-tab `BottomBar`**: Fixed `BottomBar` in `HomeScreen.kt` (previously rendered only 3 tabs `0..2`, causing `Me` to open Templates) so all 5 tabs (**Edit**, **Projects**, **Templates**, **AI Studio**, **Settings**) map accurately to indices `0..4`.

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
