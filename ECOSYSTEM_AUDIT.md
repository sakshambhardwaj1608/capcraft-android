# CapCraft Pro — Creator Ecosystem Repository Audit (Phase 0)

Date: 2026-12-24  
Repository: `https://github.com/sakshambhardwaj1608/capcraft-android` (fork of `https://github.com/bearcraft-studios/capcraft-android`)  
Current Baseline: `v0.3.0-beta` (`versionCode 300012` for `arm64-v8a`, commit `6f62900`, GitHub Actions run `51338130447` succeeded)

---

## 1. Repository Architecture Report

### Rust Workspace (`src/Cargo.toml`, edition 2024, rustc 1.93, AGPL-3.0-or-later)
| Crate | Role | Platform Coupling |
|---|---|---|
| `concat-core` | Time arithmetic, speed curves, base types | Platform-independent |
| `concat-project` | Project document (`doc.rs`, `model.rs`), commands, undo/redo, SRT, placement | Platform-independent (desktop-ready) |
| `concat-effects` | 250 effect/transition/filter packages, `.cube` LUT importer (`looks.rs`), catalogue | Platform-independent |
| `concat-text` | Title painter, embedded fonts (incl. `Noto Sans Devanagari`) | Platform-independent |
| `concat-media` | FFmpeg decoding/probing, hardware decode toggle | FFmpeg C libs (desktop & mobile) |
| `concat-render` | CPU compositor (+ optional `wgpu` feature behind flag) | Platform-independent |
| `concat-export` | MP4/H.264/H.265/GIF export pipeline | FFmpeg C libs |
| `concat-speech` | Whisper.cpp transcription + Silero VAD + TTS | Native libs |
| `concat-vision` | ONNX Runtime cutout/enhancement + pure-Rust protobuf `inspect.rs` | `ort` native runtime |
| `concat-host` | Sessions, project folders, templates (`templates.rs`), proxies, scrubs, playback, `sha2` download verifier, `ureq` model fetcher | Mostly platform-independent (`cpal`/`memmap2`, cfg unix/windows) |
| `capcraft-android` | UniFFI `=0.32.2` bridge (`cdylib` + `lib`), `#![deny(unsafe_code)]` except JNI audio init | Android bridge (`jni-sys`, `ndk-context`, `android_logger`) |
| `capcraft-android/bindgen` | UniFFI Kotlin binding generator | Build host tool |

*Note*: Upstream desktop GUI crates (`concat` / Slint, `concat-mcp`, `concat-api`) are **not** present in this Android repository (`src/apps/` does not exist), though `concat-mcp` and `schemars` remain referenced in workspace declarations.

### Android Application (`src/crates/capcraft-android/android`)
- AGP `9.2.1`, Kotlin `2.3.21`, Jetpack Compose BOM `2026.09.00`, `minSdk 29`, `targetSdk 36`, `compileSdk 37`, NDK `29.0.14206865`.
- Dependencies kept minimal: AndroidX Core/Activity/Lifecycle, Compose UI/Foundation/Material3, `kotlinx-coroutines-android`, JNA `5.19.1`, JUnit `4.13.2` (test).
- UI packages: `ui/home`, `ui/editor`, `ui/export`, `ui/templates`, `ui/ai` (12 BYOK tools + Local ONNX Engine), `ui/settings`, `ui/common`.
- Core AI package (`ai/`): zero-dep `JsonCodec`, `AiModels`, `CredentialStore` (Android Keystore AES-256-GCM), `HttpClient` (HTTPS-only `HttpURLConnection`), `AiRouter`, `TemplateSchemaEngine`, `AiStorage`, `ImagePreparer`, `AiStudioManager`, adapters for **Gemini**, **Groq**, **NVIDIA NIM**, and **Cloudflare Workers AI**.

### CI Workflows (`.github/workflows/`)
- `build-and-publish-apk.yml`: Manual cloud ARM64 Debug + Release APK build with FFmpeg caching, `sherpa-mobile.sh`, SHA-256 sums, and GitHub Release upload (`v0.3.0-beta` run `51338130447` completed with `conclusion: success`).
- `release.yml`: Upstream release automation.

---

## 2. Existing Feature Inventory

- **Core Editor**: Multi-layer timeline, trim/split/crop/rotate/merge, speed control, keyframes, beat detection & Beat-Sync Montage, voiceovers, stickers, drawing, auto-captions/SRT, undo/redo, autosave, foreground export service.
- **Effects & Media Assets**: 250 packages in `src/crates/concat-effects/packages/`, custom `.cube` LUT import (`user.*` prefix in `looks.rs`), custom `.ttf`/`.otf` font import, bundled Devanagari/Arabic/Hebrew/Bengali/Thai/CJK Noto subset fonts.
- **Template Studio**: 4 offline starter templates (*December 2026 Romantic Memories*, *Cinematic Travel Reel*, *Fast Beat-Sync Montage*, *Minimal Square Gallery*), custom 20–100 slot builder, duplicate/rename/delete, JSON directory/portable import & export (`capcraft-template`), `Command::FillSlot`.
- **AI Studio (v0.3.0-beta)**:
  - Offline **Local ONNX Engine**: protobuf inspector, op validation, `CPU`/`XNNPACK`/experimental `NNAPI`, live `run_custom_onnx_on_image` photo runner, single-model RAM guard.
  - Optional **Cloud BYOK AI** (user keys encrypted in Android Keystore): 12 creator tools (Chat, Caption, Hashtag, Script, Video Idea, Reference Image Analyzer w/ consent modal, Template Generator w/ strict allowlist validation, Editing Suggestions, Music & Beat, Prompt, Translation, Social Description), English/Hindi/Hinglish/Auto, Usage Dashboard, Saved Results.
- **Export & Device Adaptation**: `MediaCodecList` H.264/H.265 capability matrix, one-tap presets (Reels 1080p, YT 60fps, 4K, WhatsApp dynamic bitrate), automatic H.265 → H.264 fallback, RAM-aware thumbnail disk cache, thermal guard, live scrub proxy toggle.

---

## 3. Current Limitations

1. **No Secure Archive Package Format**: `concat-host/src/templates.rs` stores templates as unpacked folders (`template.json`, `meta.json`, `poster.jpg`, `assets/`) or single JSON files — no checksummed `.ccpkg` ZIP container, no Zip Slip/bomb verification, no Ed25519 signature check, no per-file SHA-256 manifest.
2. **No Unified Asset Registry**: Fonts, `.cube` LUTs, templates, ONNX models, and built-in effects live in separate directories without a shared searchable registry tracking license, attribution, commercial-use flags, dependencies, or checksums.
3. **No Marketplace Client or Local Catalog**: No browsing/search/category/moderation/version-conflict UX yet.
4. **No Declarative Plugin SDK**: No versioned `plugin.json` manifest specification, permission model, lifecycle validator, or sample plugins.
5. **No Creator Backend**: No server-side authentication, creator profiles, object storage, ratings, reviews, reporting, or moderation queue (intentionally excluded from client MVP; no privileged secrets belong in the APK).
6. **WorkManager Not Wired**: Interactive AI requests use Kotlin coroutines (`Semaphore(2)`); background package downloads/resume/Wi-Fi-only queues are planned for Phase 3.
7. **Hugging Face Inference Note**: Hugging Face is **already** the upstream origin for several offline models (`whisper.cpp`, `Kokoro-82M`, `pocket-tts`, `chatterbox-turbo`, `mediapipe_selfie_segmentation`, `slimsam-77`), documented in `THIRD_PARTY_NOTICES.md`. It is **not** currently integrated as a BYOK LLM/VLM cloud provider adapter (`router.huggingface.co` / HF Inference Providers) — planned as an optional Phase 6 addition using user-supplied read/inference tokens.
8. **Hardware Verification Gap**: No physical Android 15 device testing yet for `AndroidKeyStore`, `MediaCodec` exports, ONNX latencies, or live third-party API calls.
9. **No Desktop Frontend in Repo**: Shared Rust crates are desktop-ready, but Windows/Linux GUI is absent here (Phase 7 scope).

---

## 4. Dependency & License Report

| Component | License | Compatibility / Obligation |
|---|---|---|
| CapCraft & Concat engine | **AGPL-3.0-or-later** | Source must remain open under AGPL-3.0-or-later; preserve upstream attribution (`bearcraft-studios/capcraft-android`, `jub0t/concat`). |
| FFmpeg (mobile build) | **LGPL-2.1-or-later** | Static LGPL build without x264 via `ffmpeg-mobile.sh`. |
| whisper.cpp / ggml / Silero VAD | **MIT** | Models downloaded on demand (except bundled Silero VAD). |
| `sherpa-onnx` | **Apache-2.0** | Bundles `espeak-ng` (**GPL-3.0-or-later**) — compatible via GPLv3/AGPLv3 §13. |
| ONNX Runtime & `ort` | **MIT** / **MIT OR Apache-2.0** | Shared library shipped in `jniLibs/arm64-v8a`. |
| Cutout models (RVM / IS-Net / SlimSAM / Selfie) | **GPL-3.0** / **Apache-2.0** | Only Selfie Segmentation (462 KB) bundled; others on demand. |
| Embedded Fonts (incl. Noto Sans Devanagari) | **SIL OFL 1.1** / **Apache-2.0** | Cannot be sold standalone; keep `LICENSE-*.txt` files intact. |
| UniFFI / JNA / AndroidX / Compose / Coroutines | **MPL-2.0** / **Apache-2.0** | Standard attribution in `NOTICE.md`. |
| Lucide Icons / Material Symbols | **ISC** / **Apache-2.0** | Shipped in APK `assets/licences/`. |
| Existing Cargo.lock utility crates | `sha2`, `ring`, `zip`, `serde`, `serde_json`, `thiserror` | Already resolved in `src/Cargo.lock` — no new deps needed for Phase 1. |

**Phase 1 New Dependencies**: **None** (uses JDK/Android built-in `java.util.zip`, `java.security.MessageDigest`, `java.security.Signature`, existing `JsonCodec`, and JUnit 4).

---

## 5. Proposed Module Structure

| Logical Module | Mapped Location | Owner |
|---|---|---|
| A. Editor Core | `src/crates/concat-core`, `concat-render`, `concat-export`, `concat-media` | Rust |
| B. Project Format | `src/crates/concat-project` + Kotlin `ecosystem/SchemaMigration.kt` (mirrors format spec) | Rust (source of truth) + Kotlin mirror |
| C. Template Engine | `src/crates/concat-host/src/templates.rs`, `capcraft-android/src/templates.rs`, `ai/TemplateSchemaEngine.kt` | Rust + Kotlin validator |
| D. Creator Studio | `ui/templates/` (Phase 2 visual builder over `TemplateDraft` & `fill_slot`) | Kotlin Compose |
| E. Asset Registry | `ecosystem/AssetRegistry.kt` (Phase 1) → optional Rust bridge later for desktop parity | Kotlin (Phase 1) / Rust (Phase 7) |
| F. Marketplace Client | `ui/marketplace/` + local catalog adapter (Phase 3) | Kotlin |
| G. Plugin Manager | `ecosystem/PluginValidator.kt` (Phase 1) + lifecycle UI (Phase 4) | Kotlin |
| H. Plugin Runtime | Declarative-only registry adapter (no DEX/JAR/native `.so` execution) | Kotlin + Rust allowlist |
| I. AI Creative Services | `ai/` + `ui/ai/` (v0.3.0-beta live; optional Hugging Face adapter in Phase 6) | Kotlin |
| J. Download & Update Manager | `WorkManager` + SHA-256 + rollback (Phase 3) | Kotlin |
| K. Creator Backend | Separate repository/service (Phase 5 — PostgreSQL + S3-compatible object storage) | Independent service |
| L. Future Desktop Frontend | Reuses `concat-*` crates + `.ccpkg` + `plugin.json` spec (Phase 7) | Rust/Desktop |

---

## 6. Database & Package Schema Proposal

### `.ccpkg` Content Archive Format (Implemented in Phase 1)
ZIP container (deterministic entry order, fixed timestamp, no user media by default):
- `manifest.json` — `schemaVersion: 1`, `packageId`, `name`, `version`, `type`, `creatorId`, `minAppVersion`, `license`, `attribution`, `dependencies[]`, `permissions[]`, `files[]` (`path`, `sha256`, `mimeType`, `sizeBytes`), optional `signature`.
- `template.json` or `plugin.json` / asset definition JSON.
- `previews/`, `thumbnails/`, `assets/` (allowlisted extensions only).
- `LICENSE.txt` / `NOTICE.md`.

### Future Relational Backend Schema (Phase 5, Separate Service)
- `users(id, email_hash, role, status, created_at)`
- `creator_profiles(user_id, username, avatar_url, bio, verified, follower_count, created_at)`
- `marketplace_items(id, creator_id, type, category, title, description, license, attribution, moderation_status, is_featured, created_at)`
- `item_versions(id, item_id, version, min_app_version, file_size_bytes, sha256, signature_alg, signature_b64, key_id, object_key, created_at)`
- `asset_dependencies(item_version_id, dependency_id, min_version)`
- `plugin_permissions(item_version_id, permission_name, is_privileged)`
- `reviews(id, item_id, user_id, rating, comment, status, created_at)`
- `favorites(user_id, item_id, created_at)`
- `downloads(id, item_version_id, created_at)` *(aggregate, no user media)*
- `reports(id, item_id, reporter_id, reason, details, status, created_at)`
- `moderation_records(id, item_id, moderator_id, action, notes, created_at)`

*Payments explicitly out of scope for MVP. No backend admin keys in the Android APK.*

---

## 7. Security Threat Model

| Threat | Mitigation |
|---|---|
| **Zip Slip / Path Traversal** (`../`, `\`, absolute paths, drive letters) | Reject raw names before opening stream; verify normalized canonical target path stays strictly inside staging directory. |
| **Decompression Bomb / OOM on 6 GB RAM** | Never trust `ZipEntry.size`; cap archive size (50 MB), entry count (256), per-file uncompressed size (20 MB), total uncompressed (100 MB), and actual ratio (20:1) while streaming. |
| **Executable / Native Code Payloads** | Allowlist safe declarative extensions only; reject `.dex`, `.jar`, `.apk`, `.so`, `.dll`, `.exe`, `.sh`, `.bat`, `.ps1`, `.py`, `.js`, `.wasm`; sniff magic bytes (`ELF`, `DEX`, `MZ`, `Mach-O`, `#!`). |
| **Tampered or Sneaky Extra Files** | Per-file SHA-256 verification against `manifest.json`; reject undeclared files in archive. |
| **Unsigned / Spoofed Privileged Plugins** | Signature verification returns honest status (`VERIFIED` / `UNSIGNED` / `INVALID` / `UNSUPPORTED`); privileged permissions (`network_access`, `register_importer`, `register_exporter`) require trusted signature + explicit user consent. |
| **Malicious / Malformed AI Templates** | `TemplateSchemaEngine` allowlists real `concat-effects` IDs, sanitizes strings, rejects scripts/unknown ops, previews before approval, and Rust re-validates via `concat_project::from_document`. |
| **API Key Leakage / Supply Chain** | Android Keystore AES-256-GCM encryption, masked UI, header auth, HTTPS-only, zero keys in Git/APK/logs. |
| **Downgrade / Duplicate Package Conflicts** | Semver comparison rejects silent downgrade; atomic staging prevents overwriting a working package before full validation passes. |

---

## 8. Phased Implementation Plan

| Phase | Scope | Gate / Status |
|---|---|---|
| **Phase 0** | Repository Audit (this document) | **Complete** |
| **Phase 1** | Creator Foundation: `.ccpkg` archive format + validator, `AssetRegistry`, `SchemaMigration`, `PluginValidator`, SDK spec & sample manifests, unit tests | **Implementing Now** |
| **Phase 2** | Creator Studio UI: Visual template builder from existing project, editable text field markers, thumbnail/preview export, draft save | Next milestone |
| **Phase 3** | Marketplace MVP: Local catalog UI (20 categories incl. Regional/Hindi), search/filters, favorites, `WorkManager` download/update/rollback manager | Planned |
| **Phase 4** | Plugin SDK Tooling: CLI validator (`ccpkg-check`), in-app Plugin Manager UI, permission consent dialogs, declarative effect/asset installation | Planned |
| **Phase 5** | Creator Backend (separate repo): Auth, Creator Profiles, upload validation, signed metadata, moderation queue, reporting, takedowns | Planned |
| **Phase 6** | AI Creator Tools: Metadata/tag/thumbnail generation wired to Creator Studio + optional **Hugging Face** BYOK Inference adapter | Planned |
| **Phase 7** | Desktop Preparation: Promote `.ccpkg` / `AssetRegistry` / `PluginValidator` into shared Rust crate (`concat-ecosystem`) for Windows/Linux parity | Planned |
