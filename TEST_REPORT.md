# CapCraft Pro — Test & Build Verification Report

Date: 2026-12-24
Branch: `feat/capcraft-pro` / `main` (fork: `sakshambhardwaj1608/capcraft-android`)
Version: `0.8.0-beta` (`versionCode 800012` for `arm64-v8a`)

## 1. Build Artifacts (Verified)

| Artifact | Path | Size | SHA-256 |
|---|---|---|---|
| Debug APK (`arm64-v8a`, `v0.8.0-beta`) | `dist/capcraft-pro-0.8.0-beta-arm64-v8a-debug.apk` | 148 MB | `0ba33c430eedb13ca4bad08dc3b68bd68696fc611e1faa385fd2ea4114193f45` |
| Release APK (`arm64-v8a`, `v0.8.0-beta`) | `dist/capcraft-pro-0.8.0-beta-arm64-v8a-release.apk` | 111 MB | `dea67a3159e511448118f189d15166fb79591e53a0d25d45895c23bb5d1e5c8e` |

> Both APKs (`assembleDebug` and `assembleRelease` with R8 + `lintVitalRelease`) built cleanly from `v0.8.0-beta` including Phase E AI Director & Edit by Text (`AiDirectorLogic.kt`, `AiDirectorPanel.kt`), in-app Hugging Face / upstream engine model downloads (`ai_studio.rs`, `ModelDownloadCatalog.kt`, `AiStudioScreen.kt`), Phase D VFX Studio, Phase C Color & Audio Studio, Phase B Motion Studio, Phase A (`stability.rs`, `TimelineProSheet.kt`), Creator Foundation (`ecosystem/`), and Multi-Provider BYOK AI Studio (`ai/`).

### APK Metadata (`aapt2 dump badging` — release)
- Release package: `io.github.artcraftandroid.capcraft`
- `versionName`: `0.8.0-beta`, `versionCode`: `800012`
- `compileSdkVersion`: `37`, `targetSdkVersion`: `36`, `minSdkVersion`: `29`
- Signing: `apksigner verify` passed (APK Signature Scheme v2) on both Debug and Release APKs (signed with Android Debug certificate locally; pass `CAPCRAFT_KEYSTORE` for production signing).

## 2. Automated Tests Executed

| Suite | Command | Result |
|---|---|---|
| Android JUnit 4 suite (all 9 classes) | `./gradlew testDebugUnitTest -Pcapcraft.abis=arm64-v8a` | **53 passed, 0 failed, 0 skipped** (0.589s total) |
| — `AiRouterAndSecurityTest` | router/security/AES-GCM/consent/free-tier/cancel | **10 passed** |
| — `ProviderAdaptersTest` | Gemini/Groq/NVIDIA/Cloudflare mocked adapters | **6 passed** |
| — `TemplateAndStorageTest` | template schema validator & offline storage | **5 passed** |
| — `EcosystemFoundationTest` | `.ccpkg` Zip Slip/bomb/ELF/SHA-256/`AssetRegistry`/`PluginValidator` | **9 passed** |
| — `PhaseATimelineTest` | frame-step math, markers, locks, names, solo toggle, clip search, RAM track budget | **5 passed** |
| — `MotionStudioLogicTest` | 13 `KeyProperty` names, Bezier solver, interpolation, legacy ease strings, copy/paste/align, 10 presets | **4 passed** |
| — `PhaseCStudioTest` | `concat.adjust` update/reset preserving other FX, bounded auto-balance RGB math, `concat.loudness` ordered last, auto-duck gap merge & no-overlap null | **4 passed** |
| — `PhaseDVfxTest` | `AppliedFilter` `enabled` & `keys` round-trip, bypass toggle, reorder/duplicate/reset/remove bounds, Luma/Chroma key clamping & invert, transition-free catalog & 14 blend modes | **5 passed** |
| — `PhaseEAiDirectorTest` | offline wedding/Hindi plan skipping locked track, slow-mo/vertical/silence/ducking music selection, cloud allowlist rejection (shell/locked/bad patch/bad transition), malformed JSON, HTTPS Hugging Face catalog validation | **5 passed** |
| Android ARM64 release Rust build | `:app:cargoBuildDebug`, `:app:cargoBuildRelease` | **Passed** (recompiled `capcraft-android` w/ `ai_studio.rs` download/cancel/delete) |
| UniFFI Kotlin bindings | `:app:uniffiBindgenDebug`, `:app:uniffiBindgenRelease` | **Passed** |
| Kotlin Compose compile + R8 + Lint Vital | `:app:compileDebugKotlin`, `:app:compileReleaseKotlin`, `:app:minifyReleaseWithR8`, `:app:lintVitalRelease` | **Passed** (0 errors; 0 warnings in new files) |
| APK signature check | `apksigner verify` | **Passed** |

## 3. Not Yet Tested on Physical Hardware / Honest Limitations

- Live end-to-end device download of `download_engine_model` from Hugging Face / GitHub mirror and browser handoff from `HuggingFaceModelsSheet` have **not** been tested on a physical Android phone yet.
- Custom `.onnx` models downloaded manually from Hugging Face (`MODNet`, `GFPGAN`, `RMBG-1.4`) vary in tensor input/output shapes; always inspect and smoke-test them inside ONNX AI Studio (`+ .onnx` → Inspect → Test). Note: `briaai/RMBG-1.4` is **non-commercial** unless licensed from BRIA.
- VFX Studio does **not** yet implement track mattes or arbitrary node-graph compositing; Color Studio remains **SDR (8-bit Rec.709)**.
- Rust `#[cfg(test)]` tests inside `src/crates/capcraft-android/src/stability.rs` were **not executed** via host `cargo test` (Android cross-compile only).
- Live end-to-end HTTPS calls against real Gemini/Groq/NVIDIA/Cloudflare API keys (including AI Director Cloud mode) and physical Android 15 (6 GB RAM) benchmarks/thermal testing remain pending.

## 4. Environment Note

`repo.maven.apache.org` returned HTTP 429 on this VM's shared NAT IP; Gradle resolved cleanly via Google's official Maven Central mirror through an external scratch `--init-script`.


