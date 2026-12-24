# CapCraft Pro — Test & Build Verification Report

Date: 2026-12-24
Branch: `feat/capcraft-pro` / `main` (fork: `sakshambhardwaj1608/capcraft-android`)
Version: `0.7.0-beta` (`versionCode 700012` for `arm64-v8a`)

## 1. Build Artifacts (Verified)

| Artifact | Path | Size | SHA-256 |
|---|---|---|---|
| Debug APK (`arm64-v8a`, `v0.7.0-beta`) | `dist/capcraft-pro-0.7.0-beta-arm64-v8a-debug.apk` | 143 MB | `821a95f634937ca1f4fa1fdad2aa618b9890453fecd31e3be7c59d6f163135cb` |
| Release APK (`arm64-v8a`, `v0.7.0-beta`) | `dist/capcraft-pro-0.7.0-beta-arm64-v8a-release.apk` | 111 MB | `d62166701a09fb2abb96fd2470c56880b0fb0be4ad8210d7f55c1268705aa752` |

> Both APKs (`assembleDebug` and `assembleRelease` with R8 + `lintVitalRelease`) built cleanly from `v0.7.0-beta` including Phase D VFX & Compositing Studio (`VfxStudioLogic.kt`, `VfxStudioPanel.kt`), Phase C Color & Audio Studio, Phase B Motion Studio, Phase A (`stability.rs`, `TimelineProSheet.kt`), Creator Foundation (`ecosystem/`), and Multi-Provider BYOK AI Studio (`ai/`).

### APK Metadata (`aapt2 dump badging` — release)
- Release package: `io.github.artcraftandroid.capcraft`
- `versionName`: `0.7.0-beta`, `versionCode`: `700012`
- `compileSdkVersion`: `37`, `targetSdkVersion`: `36`, `minSdkVersion`: `29`
- Signing: `apksigner verify` passed (APK Signature Scheme v2) on both Debug and Release APKs (signed with Android Debug certificate locally; pass `CAPCRAFT_KEYSTORE` for production signing).

## 2. Automated Tests Executed

| Suite | Command | Result |
|---|---|---|
| Android JUnit 4 suite (all 8 classes) | `./gradlew testDebugUnitTest -Pcapcraft.abis=arm64-v8a` | **48 passed, 0 failed, 0 skipped** (0.421s total) |
| — `AiRouterAndSecurityTest` | router/security/AES-GCM/consent/free-tier/cancel | **10 passed** |
| — `ProviderAdaptersTest` | Gemini/Groq/NVIDIA/Cloudflare mocked adapters | **6 passed** |
| — `TemplateAndStorageTest` | template schema validator & offline storage | **5 passed** |
| — `EcosystemFoundationTest` | `.ccpkg` Zip Slip/bomb/ELF/SHA-256/`AssetRegistry`/`PluginValidator` | **9 passed** |
| — `PhaseATimelineTest` | frame-step math, markers, locks, names, solo toggle, clip search, RAM track budget | **5 passed** |
| — `MotionStudioLogicTest` | 13 `KeyProperty` names, Bezier solver, interpolation, legacy ease strings, copy/paste/align, 10 presets | **4 passed** |
| — `PhaseCStudioTest` | `concat.adjust` update/reset preserving other FX, bounded auto-balance RGB math, `concat.loudness` ordered last, auto-duck gap merge & no-overlap null | **4 passed** |
| — `PhaseDVfxTest` | `AppliedFilter` `enabled` & `keys` round-trip, bypass toggle, reorder/duplicate/reset/remove bounds, Luma/Chroma key clamping & invert, transition-free catalog & 14 blend modes | **5 passed** |
| Android ARM64 release Rust build | `:app:cargoBuildDebug`, `:app:cargoBuildRelease` | **Passed** |
| UniFFI Kotlin bindings | `:app:uniffiBindgenDebug`, `:app:uniffiBindgenRelease` | **Passed** |
| Kotlin Compose compile + R8 + Lint Vital | `:app:compileDebugKotlin`, `:app:compileReleaseKotlin`, `:app:minifyReleaseWithR8`, `:app:lintVitalRelease` | **Passed** (0 errors; 0 warnings in new files) |
| APK signature check | `apksigner verify` | **Passed** |

## 3. Not Yet Tested on Physical Hardware / Honest Limitations

- VFX Studio does **not** yet implement track mattes or arbitrary node-graph compositing (explicitly disclosed in the UI).
- Color Studio operates explicitly in **SDR (8-bit Rec.709)**; HDR decoding/grading/export is not implemented.
- Audio Studio exposes verified FFmpeg clip filter chains, Rust `matchLoudness` / `removePauses` (invoked with an empty transcript list from this panel), and keyframe Auto-Ducking (no standalone parametric EQ graph UI or live voiceover ducking).
- Rust `#[cfg(test)]` tests inside `src/crates/capcraft-android/src/stability.rs` were **not executed** via host `cargo test` in this turn (Android cross-compile only).
- Live end-to-end HTTPS calls against real Gemini/Groq/NVIDIA/Cloudflare API keys.
- Physical Android 15 (6 GB RAM) device testing: multi-effect GPU/WGSL stack playback latency, Luma/Chroma key preview ergonomics, Color/Audio Studio touch ergonomics, `TimelineProSheet` layout, snapshot restore + relink, `AndroidKeyStore`, `MediaCodec` H.264/H.265 benchmarks, thermal throttling, and comparative editor benchmarks.

## 4. Environment Note

`repo.maven.apache.org` returned HTTP 429 on this VM's shared NAT IP; Gradle resolved cleanly via Google's official Maven Central mirror through an external scratch `--init-script`.


