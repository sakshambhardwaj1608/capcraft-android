# CapCraft Pro — Test & Build Verification Report

Date: 2026-12-24
Branch: `feat/capcraft-pro` / `main` (fork: `sakshambhardwaj1608/capcraft-android`)
Version: `0.4.0-beta` (`versionCode 400012` for `arm64-v8a`)

## 1. Build Artifacts (Verified)

| Artifact | Path | Size | SHA-256 |
|---|---|---|---|
| Debug APK (`arm64-v8a`, `v0.4.0-beta`) | `dist/capcraft-pro-0.4.0-beta-arm64-v8a-debug.apk` | 143 MB | `3f93fcd79deccd204e5a72b6293d7632c716ee6a81a93fbd2a92c680b49d9da1` |
| Release APK (`arm64-v8a`, `v0.4.0-beta`) | `dist/capcraft-pro-0.4.0-beta-arm64-v8a-release.apk` | 111 MB | `2a9b7ade2ccd3431e8d83a137266bd461f0505b82487d3539d08809b85097228` |

> Both APKs (`assembleDebug` and `assembleRelease` with R8 + `lintVitalRelease`) were built cleanly from `v0.4.0-beta` including Phase A (`stability.rs`, `TimelineProLogic.kt`, `TimelineProSheet.kt`, frame stepping, undoable markers, track controls, health/relink/snapshots), Creator Foundation (`ecosystem/`), and Multi-Provider BYOK AI Studio (`ai/`).

### APK Metadata (`aapt2 dump badging` — release)
- Release package: `io.github.artcraftandroid.capcraft`
- `versionName`: `0.4.0-beta`, `versionCode`: `400012`
- `compileSdkVersion`: `37`, `targetSdkVersion`: `36`, `minSdkVersion`: `29`
- Signing: `apksigner verify` passed on both Debug and Release APKs (signed with Android Debug certificate locally; pass `CAPCRAFT_KEYSTORE` for production signing).

## 2. Automated Tests Executed

| Suite | Command | Result |
|---|---|---|
| Android JUnit 4 suite (all 5 classes) | `./gradlew testDebugUnitTest -Pcapcraft.abis=arm64-v8a` | **35 passed, 0 failed, 0 skipped** (0.504s total) |
| — `AiRouterAndSecurityTest` | router/security/AES-GCM/consent/free-tier/cancel | **10 passed** |
| — `ProviderAdaptersTest` | Gemini/Groq/NVIDIA/Cloudflare mocked adapters | **6 passed** |
| — `TemplateAndStorageTest` | template schema validator & offline storage | **5 passed** |
| — `EcosystemFoundationTest` | `.ccpkg` Zip Slip/bomb/ELF/SHA-256/`AssetRegistry`/`PluginValidator` | **9 passed** |
| — `PhaseATimelineTest` | frame-step math, markers, locks, names, solo toggle, clip search, RAM track budget | **5 passed** |
| Android ARM64 release Rust build | `:app:cargoBuildDebug`, `:app:cargoBuildRelease` | **Passed** |
| UniFFI Kotlin bindings | `:app:uniffiBindgenDebug`, `:app:uniffiBindgenRelease` | **Passed** |
| Kotlin Compose compile + R8 + Lint Vital | `:app:compileDebugKotlin`, `:app:compileReleaseKotlin`, `:app:minifyReleaseWithR8`, `:app:lintVitalRelease` | **Passed** (0 errors; 1 minor unused `!!` warning in `PackageArchive.kt:276`) |
| APK signature check | `apksigner verify` | **Passed** |

## 3. Not Yet Tested on Physical Hardware / Host Runner

- Rust `#[cfg(test)]` tests inside `src/crates/capcraft-android/src/stability.rs` were compiled in spirit of module correctness, **not executed** via `cargo test` on host in this turn (Android cross-compile only).
- Live end-to-end HTTPS calls against real Gemini/Groq/NVIDIA/Cloudflare API keys.
- Physical Android 15 (6 GB RAM) device testing: `TimelineProSheet` touch/IME layout, frame-stepping scrub responsiveness, snapshot restore + relink via system `OpenDocument` picker, `AndroidKeyStore`, `MediaCodec` H.264/H.265 benchmarks, thermal throttling, and comparative editor benchmarks.

## 4. Environment Note

`repo.maven.apache.org` returned HTTP 429 on this VM's shared NAT IP; Gradle resolved cleanly via Google's official Maven Central mirror through an external scratch `--init-script`.

