# CapCraft Pro — Test & Build Verification Report

Date: 2026-12-24
Branch: `feat/capcraft-pro` / `main` (fork: `sakshambhardwaj1608/capcraft-android`)
Version: `0.10.0-beta` (`versionCode 1000012` for `arm64-v8a`)

## 1. Build Artifacts (Verified)

| Artifact | Path | Size | SHA-256 |
|---|---|---|---|
| Debug APK (`arm64-v8a`, `v0.10.0-beta`) | `dist/capcraft-pro-0.10.0-beta-arm64-v8a-debug.apk` | 144 MB | `fa97b79eac2a79640558890e8b3d9795dfd0b34233d48bf42e138faab5fc964a` |
| Release APK (`arm64-v8a`, `v0.10.0-beta`) | `dist/capcraft-pro-0.10.0-beta-arm64-v8a-release.apk` | 111 MB | `9896056c7427b9a244ca5d4f32e5552bb9b9c5b29e3729d958cbff338c29be13` |

> Both APKs (`assembleDebug` and `assembleRelease` with R8 + `lintVitalRelease`) built cleanly from `v0.10.0-beta` (bug audit fixes + Play-Store-style in-app auto-updater + Phase G Smart Reframe & Subtitle Studio).

### APK Metadata (`aapt2 dump badging` — release)
- Release package: `io.github.artcraftandroid.capcraft`
- `versionName`: `0.10.0-beta`, `versionCode`: `1000012`
- `compileSdkVersion`: `37`, `targetSdkVersion`: `36`, `minSdkVersion`: `29`
- Signing: `apksigner verify` passed on both Debug and Release APKs (signed with Android Debug certificate locally; configure `CAPCRAFT_KEYSTORE_BASE64`, `CAPCRAFT_KEYSTORE_PASSWORD`, `CAPCRAFT_KEY_ALIAS`, `CAPCRAFT_KEY_PASSWORD` in GitHub Secrets for persistent signing enabling one-tap in-place upgrades).

## 2. Automated Tests Executed

| Suite | Command | Result |
|---|---|---|
| Android JUnit 4 suite (all 12 classes) | `./gradlew testDebugUnitTest -Pcapcraft.abis=arm64-v8a` | **68 passed, 0 failed, 0 skipped** |
| — `AiRouterAndSecurityTest` | router/security/AES-GCM/consent/free-tier/cancel | **10 passed** (0.242s) |
| — `ProviderAdaptersTest` | Gemini/Groq/NVIDIA/Cloudflare mocked adapters | **6 passed** (0.04s) |
| — `TemplateAndStorageTest` | template schema validator & offline storage | **5 passed** (0.057s) |
| — `EcosystemFoundationTest` | `.ccpkg` Zip Slip/bomb/ELF/SHA-256/`AssetRegistry`/`PluginValidator` | **9 passed** (0.081s) |
| — `AppUpdaterLogicTest` | semver prerelease ordering, `/releases` parsing, `SHA256SUMS.txt` extraction | **3 passed** (0.004s) |
| — `PhaseATimelineTest` | frame-step math, markers, locks, names, solo toggle, clip search, RAM track budget | **5 passed** (0.004s) |
| — `MotionStudioLogicTest` | 13 `KeyProperty` names, Bezier solver, interpolation, legacy ease strings, copy/paste/align, 10 presets | **4 passed** (0.008s) |
| — `PhaseCStudioTest` | `concat.adjust` update/reset preserving other FX, bounded auto-balance RGB math, `concat.loudness` ordered last, auto-duck gap merge & no-overlap null | **4 passed** (0.011s) |
| — `PhaseDVfxTest` | `AppliedFilter` `enabled` & `keys` round-trip, bypass toggle, reorder/duplicate/reset/remove bounds, Luma/Chroma key clamping & invert, transition-free catalog & 14 blend modes | **5 passed** (0.006s) |
| — `PhaseEAiDirectorTest` | offline wedding/Hindi plan skipping locked track, slow-mo/vertical/silence/ducking music selection, cloud allowlist rejection (shell/locked/bad patch/bad transition), malformed JSON, HTTPS Hugging Face catalog validation | **5 passed** (0.029s) |
| — `PhaseFMediaIntelTest` | Laplacian sharpness, exposure labels, 64-bit `dHash` duplicate clustering + best-shot, smart search/tags, head/tail motion scene cut, track stability spike detection + 3-point smoothing | **6 passed** (0.015s) |
| — `PhaseGStudioTest` | custom even canvas clamping, cover scale & edge-safe focus offsets, Fit+Blur JSON, embedded `Noto Sans Devanagari` Hindi preset, timing-conserving karaoke splitter, speaker tag & SRT/VTT formatting | **6 passed** (0.008s) |
| Android ARM64 release Rust build | `:app:cargoBuildDebug`, `:app:cargoBuildRelease` | **Passed** |
| UniFFI Kotlin bindings | `:app:uniffiBindgenDebug`, `:app:uniffiBindgenRelease` | **Passed** |
| Kotlin Compose compile + R8 + Lint Vital | `:app:compileDebugKotlin`, `:app:compileReleaseKotlin`, `:app:minifyReleaseWithR8`, `:app:lintVitalRelease` | **Passed** (0 errors; 0 warnings in new files) |
| APK signature check | `apksigner verify` | **Passed** |

## 3. Prior CI Verification
- GitHub Actions run `51565855670` (`v0.9.1-beta`): **completed / success**.

## 4. Not Yet Tested on Physical Hardware / Honest Limitations

- **In-app update end-to-end install** (`AppUpdater.downloadAndVerify` → `FileProvider` → Android PackageInstaller) has **not** yet been run on a physical Android phone. Also, **seamless in-place upgrades without uninstalling require persistent signing secrets** (`CAPCRAFT_KEYSTORE_BASE64`, `CAPCRAFT_KEYSTORE_PASSWORD`, `CAPCRAFT_KEY_ALIAS`, `CAPCRAFT_KEY_PASSWORD`) in GitHub repository secrets; otherwise GitHub runners generate a different ephemeral debug certificate per build.
- **Smart Reframe** AI person-tracking launches the existing `AutoReframe` panel; manual/preset reframing applies immediately with safe-area overlay preview, and `applyFraming` invokes `applyBatch` + `setBackground`/`setClipBackground` (2 undo steps).
- **Karaoke word-chunk splitting** divides timing proportionally by character length (not word-level forced audio alignment).
- Media Intelligence uses **classical local on-device CV** (Laplacian blur, `dHash`, Rec.709 exposure, MAD scene delta, SAD patch tracking).
- VFX Studio does **not** yet implement track mattes or arbitrary node-graph compositing; Color Studio remains **SDR (8-bit Rec.709)**.
- Rust `#[cfg(test)]` tests were **not executed** via host `cargo test` in this release (Android cross-compile only; `cargoBuildDebug`/`cargoBuildRelease` succeeded).
- Live end-to-end HTTPS calls against real Gemini/Groq/NVIDIA/Cloudflare API keys and physical Android 15 (6 GB RAM) benchmarks/thermal testing remain pending.

## 5. Environment Note

`repo.maven.apache.org` returned HTTP 429 on this VM's shared NAT IP; Gradle resolved cleanly via Google's official Maven Central mirror through an external scratch `--init-script`.


