# CapCraft Pro — Android-Only Advanced Editor Roadmap (Phases A–I)

**Platform Scope**: **Android smartphones and tablets ONLY** (`minSdk 29`, `targetSdk 36`, `compileSdk 37`, `arm64-v8a`).  
No Windows, Linux, macOS, iOS, or desktop frontend work is planned or pursued in this repository.

**Reuse Policy**: Preserves and extends the existing Rust engine (`concat-*` + `capcraft-android` UniFFI `=0.32.2`), Jetpack Compose UI, Template Studio, BYOK AI Studio (`ai/`), ONNX Studio (`ai_studio.rs`), Asset Registry & `.ccpkg` foundation (`ecosystem/`), and Export Engine.

---

## Verified Starting Point (`v0.3.0-beta` + Phase 1 Foundation)
- **Already working in engine/app**: Multi-layer timeline (`lanes.rs`, `Timeline.kt`), trim/split/merge/freeze/reverse/extract-audio, speed & speed curves, basic keyframes (`toggle_keyframe`), transitions & 250 `concat-effects` packages, chroma key, masks, motion tracking & camera tracking panels, beat detection & Beat-Sync Montage, voiceovers, auto-captions/SRT, undo/redo with named history (`history.rs`), autosave, foreground export service, `MediaCodec` H.264/H.265 presets & fallback, 4 starter templates + 20–100 slot builder, 12 BYOK AI tools (Gemini/Groq/NVIDIA/Cloudflare), offline Local ONNX runner, and `.ccpkg` / `AssetRegistry` / `PluginValidator` core.
- **Not yet tested on physical Android hardware**: Device benchmarks, `AndroidKeyStore`, `MediaCodec` export speeds, thermal throttling, and live cloud API keys. No competitor performance superiority is claimed without measured benchmarks.

---

## Phased Execution Plan (Part 21 Order)

| Phase | Focus | Key Engine / UI Additions | Status |
|---|---|---|---|
| **Phase A** | **Professional Timeline & Project Stability** | `stability.rs` (immutable project snapshots, safe auto-backup restore, integrity check, missing media detection & relink, cache cleanup keeping `reverse-`/`enhance-`/`stabilize-`); frame-by-frame stepping (`◀ 1f` / `1f ▶`); persistent undoable timeline markers (`capcraftMarkers`); Track Manager sheet (mute/hide/solo/lock/rename + RAM-aware track budget); clip/marker search; compact/expanded timeline toggle; snap toggle | **Done (`v0.4.0-beta`)** |
| **Phase B** | **Keyframe & Motion Studio** | `MotionStudioLogic.kt` + `MotionStudioPanel.kt` over all 13 real `KeyProperty` values (transform, volume, 7 mask props), cubic-Bezier solver, 10 undoable presets (Ken Burns/Pan/Drift/Pop/Tilt/Parallax/Fade/Audio Swell), Copy/Paste/Duplicate/Align Evenly, 2D motion path canvas, easing strip, direct link to `GraphsPanel` | **Done (`v0.5.0-beta`)** |
| **Phase C** | **Color & Audio Studio** | `ColorStudioLogic.kt` + `ColorStudioPanel.kt` (5 tabs: Presets, Tone w/ 13 `concat.adjust` knobs, Wheels, `capcraft.adjust-plus` HSL, Curves, Before/After, local RGB Auto Balance, Copy/Paste/Match All, explicit SDR Rec.709 notice) + `AudioStudioLogic.kt` + `AudioStudioPanel.kt` (3 tabs: Clean & Master, Tone & EQ over 8 FFmpeg packages w/ `loudnorm` last, `matchLoudness`, `removePauses`, undoable keyframe Auto-Ducking) | **Done (`v0.6.0-beta`)** |
| **Phase D** | **VFX & Compositing** | `VfxStudioLogic.kt` + `VfxStudioPanel.kt` (4 tabs: Stack w/ `AppliedFilter.enabled` bypass, reorder, duplicate, reset, verbatim `keys` preservation; Add FX w/ 16 verified non-transition effect packages + adjustment/blur layers; Keying w/ Luma Key + invert, Chroma Key + spill, Feather Edge; Composite w/ 14 blend modes, opacity, mask/layer shortcuts, honest track-matte note) | **Done (`v0.7.0-beta`)** |
| **Phase E** | **AI Director & Edit by Text** | `AiDirectorLogic.kt` + `AiDirectorPanel.kt` (10 styles, offline English/Hinglish/Hindi rule planner + optional BYOK Cloud AI JSON schema, strict allowlist validation, locked-track skip, mandatory Preview & Approval, History + Undo) + in-app SHA-256 `download_engine_model` / `HuggingFaceModelsSheet` in ONNX Studio | **Done (`v0.8.0-beta`)** |
| **Phase F** | **AI Object Tracking & Media Intelligence** | `MediaIntelligenceLogic.kt` + `MediaIntelligencePanel.kt` (offline 64×36 thumbnail scan: Laplacian blur, Rec.709 exposure, contrast, 64-bit `dHash` duplicate clusters, best-shot & energy ordering, motion/scene-cut delta, smart search, plus 2D tracking QA spike detection & undoable 3-point smoothing) | **Done (`v0.9.0-beta`)** |
| **Phase G** | **Smart Reframe & Advanced Subtitles** | `SmartReframeLogic.kt` + `SmartReframePanel.kt` (9:16/16:9/1:1/4:5/3:4/4:3/21:9 + custom even dims, live safe-area canvas, Fill/Fit+Blur/Fit+Black, focus/zoom/pan, `fillAll` fix, AI Auto-Reframe shortcut) + `SubtitleStudioLogic.kt` + `SubtitleStudioPanel.kt` (7 presets incl. embedded `Noto Sans Devanagari` Hindi, 1-undo karaoke word-chunk splitter, `[Speaker]` tagger, Reels-safe Y presets, UTF-8 `.srt`/`.vtt` export) + Play-Store-style in-app GitHub auto-updater | **Done (`v0.10.0-beta`)** |
| **Phase H** | **Render Optimization & Export Queue** | Background export queue, storage/time estimator, software fallback diagnostics, VFR/mixed-FPS validation | Planned |
| **Phase I** | **Creator Workflow Integration & QA** | Connect Creator Studio UI & local Marketplace UI to `ecosystem/` `.ccpkg` + `AssetRegistry` + `PluginValidator`; optional Hugging Face BYOK adapter; real Android 15 6 GB RAM hardware benchmark suite | Planned |

---

## Phase A Rules & Non-Goals
- **No fake buttons**: Every control added in Phase A calls a real Rust/engine function (`stability.rs`, `setTimelineExtra`, `SetTrackFlag`, `apply_batch`) or real Compose state (zoom/height/snap).
- **Zero destructive shortcuts**: Restoring a snapshot always creates an automatic `"Before Restore"` snapshot first; cache cleanup strictly refuses to touch user media or `KEPT_COPIES` (`reverse-`, `enhance-`, `stabilize-`).
- **6 GB RAM friendly**: Snapshots copy only `concat.json` (tiny JSON manifest, typically tens of KB), never duplicating multi-GB source video files.
