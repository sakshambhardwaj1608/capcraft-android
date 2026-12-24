# CapCraft Pro — Test & Build Verification Report

Date: 2026-12-24
Branch: `feat/capcraft-pro` / `main` (fork: `sakshambhardwaj1608/capcraft-android`)
Version: `0.9.0-beta` (`versionCode 900012` for `arm64-v8a`)

## 1. Build Artifacts (Verified)

| Artifact | Path | Size | SHA-256 |
|---|---|---|---|
| Debug APK (`arm64-v8a`, `v0.9.0-beta`) | `dist/capcraft-pro-0.9.0-beta-arm64-v8a-debug.apk` | 144 MB | `3cc652477c075bdc9ea7ba7c7b0502906dba28e9fb91e4efe9436eb372acc1e9` |
| Release APK (`arm64-v8a`, `v0.9.0-beta`) | `dist/capcraft-pro-0.9.0-beta-arm64-v8a-release.apk` | 111 MB | `a6b970b390d5f59c04fdd13b2c28df240b0fa88eedcda08597059c258bad2f78` |

> Both APKs (`assembleDebug` and `assembleRelease` with R8 + `lintVitalRelease`) built cleanly from `v0.9.0-beta` including Phase F Tracking QA & Offline Media Intelligence (`MediaIntelligenceLogic.kt`, `MediaIntelligencePanel.kt`), Phase E AI Director & Edit by Text + Hugging Face downloads, Phase D VFX Studio, Phase C Color & Audio Studio, Phase B Motion Studio, Phase A (`stability.rs`, `TimelineProSheet.kt`), Creator Foundation (`ecosystem/`), and Multi-Provider BYOK AI Studio (`ai/`).

### APK Metadata (`aapt2 dump badging` — release)
- Release package: `io.github.artcraftandroid.capcraft`
- `versionName`: `0.9.0-beta`, `versionCode`: `900012`
- `compileSdkVersion`: `37`, `targetSdkVersion`: `36`, `minSdkVersion`: `29`
- Signing: `apksigner verify` passed (APK Signature Scheme v2) on both Debug and Release APKs (signed with Android Debug certificate locally; pass `CAPCRAFT_KEYSTORE` for production signing).

## 2. Automated Tests Executed

| Suite | Command | Result |
|---|---|---|
| Android JUnit 4 suite (all 10 classes) | `./gradlew testDebugUnitTest -Pcapcraft.abis=arm64-v8a` | **59 passed, 0 failed, 0 skipped** (0.564s total) |
| — `AiRouterAndSecurityTest` | router/security/AES-GCM/consent/free-tier/cancel | **10 passed** |
| — `ProviderAdaptersTest` | Gemini/Groq/NVIDIA/Cloudflare mocked adapters | **6 passed** |
| — `TemplateAndStorageTest` | template schema validator & offline storage | **5 passed** |
| — `EcosystemFoundationTest` | `.ccpkg` Zip Slip/bomb/ELF/SHA-256/`AssetRegistry`/`PluginValidator` | **9 passed** |
| — `PhaseATimelineTest` | frame-step math, markers, locks, names, solo toggle, clip search, RAM track budget | **5 passed** |
| — `MotionStudioLogicTest` | 13 `KeyProperty` names, Bezier solver, interpolation, legacy ease strings, copy/paste/align, 10 presets | **4 passed** |
| — `PhaseCStudioTest` | `concat.adjust` update/reset preserving other FX, bounded auto-balance RGB math, `concat.loudness` ordered last, auto-duck gap merge & no-overlap null | **4 passed** |
| — `PhaseDVfxTest` | `AppliedFilter` `enabled` & `keys` round-trip, bypass toggle, reorder/duplicate/reset/remove bounds, Luma/Chroma key clamping & invert, transition-free catalog & 14 blend modes | **5 passed** |
| — `PhaseEAiDirectorTest` | offline wedding/Hindi plan skipping locked track, slow-mo/vertical/silence/ducking music selection, cloud allowlist rejection (shell/locked/bad patch/bad transition), malformed JSON, HTTPS Hugging Face catalog validation | **5 passed** |
| — `PhaseFMediaIntelTest` | Laplacian sharpness, exposure labels, 64-bit `dHash` duplicate clustering + best-shot, smart search/tags, head/tail motion scene cut, track stability spike detection + 3-point smoothing | **6 passed** |
| Android ARM64 release Rust build | `:app:cargoBuildDebug`, `:app:cargoBuildRelease` | **Passed** |
| UniFFI Kotlin bindings | `:app:uniffiBindgenDebug`, `:app:uniffiBindgenRelease` | **Passed** |
| Kotlin Compose compile + R8 + Lint Vital | `:app:compileDebugKotlin`, `:app:compileReleaseKotlin`, `:app:minifyReleaseWithR8`, `:app:lintVitalRelease` | **Passed** (0 errors; 0 warnings in new files) |
| APK signature check | `apksigner verify` | **Passed** |

## 3. Not Yet Tested on Physical Hardware / Honest Limitations

- Media Intelligence uses **classical local on-device CV** (Laplacian blur, `dHash`, Rec.709 exposure, MAD scene delta, SAD patch tracking). Neural face/person bounding-box detection and semantic tagging require importing a compatible local ONNX model in AI Studio.
- Live device download of `download_engine_model` from Hugging Face / GitHub mirror and browser handoff from `HuggingFaceModelsSheet` have **not** been tested on a physical Android phone yet.
- VFX Studio does **not** yet implement track mattes or arbitrary node-graph compositing; Color Studio remains **SDR (8-bit Rec.709)**.
- Rust `#[cfg(test)]` tests inside `src/crates/capcraft-android/src/stability.rs` were **not executed** via host `cargo test` (Android cross-compile only).
- Live end-to-end HTTPS calls against real Gemini/Groq/NVIDIA/Cloudflare API keys and physical Android 15 (6 GB RAM) benchmarks/thermal testing remain pending.

## 4. Environment Note

`repo.maven.apache.org` returned HTTP 429 on this VM's shared NAT IP; Gradle resolved cleanly via Google's official Maven Central mirror through an external scratch `--init-script`.


