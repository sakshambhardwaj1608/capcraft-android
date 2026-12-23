# CapCraft Pro — Test & Build Verification Report

Date: 2026-12-23
Branch: `feat/capcraft-pro` / `main` (fork: `sakshambhardwaj1608/capcraft-android`)
Version: `0.3.0-beta` (`versionCode 300012` for `arm64-v8a`)

## 1. Build Artifacts (Verified)

| Artifact | Path | Size | SHA-256 |
|---|---|---|---|
| Debug APK (`arm64-v8a`, `v0.3.0-beta`) | `dist/capcraft-pro-0.3.0-beta-arm64-v8a-debug.apk` | 142 MB | `728eb38c7a6ac8b8a9b810e645690af6a86965d5d757afccebb715ca0d4cace9` |
| Release APK (`arm64-v8a`, `v0.3.0-beta`) | `dist/capcraft-pro-0.3.0-beta-arm64-v8a-release.apk` | 111 MB | `951bb177334552196a3afe6d056b57af734e84896d4f59eb6d8e8bb383c4d7b9` |

> Both APKs (`assembleDebug` and `assembleRelease` with R8 + `lintVitalRelease`) were built cleanly from the `v0.3.0-beta` source tree including the multi-provider AI Studio (Gemini, Groq, NVIDIA NIM, Cloudflare Workers AI), Android Keystore BYOK storage, `AiRouter`, Reference Image Analyzer, strict AI-to-Template JSON v1 validator, Usage Dashboard, Saved Results, preserved offline Local ONNX Engine, and the 5-tab `BottomBar` fix.

### APK Metadata (`aapt2 dump badging` — release)
- Release package: `io.github.artcraftandroid.capcraft`
- `versionName`: `0.3.0-beta`, `versionCode`: `300012`
- `compileSdkVersion`: `37`, `targetSdkVersion`: `36`, `minSdkVersion`: `29`
- Permissions include `INTERNET` and `ACCESS_NETWORK_STATE` (no extra storage/tracking permissions added).
- Signing: `apksigner verify` passed on both Debug and Release APKs (local build signed with Android Debug certificate because no `CAPCRAFT_KEYSTORE` env var was provided).
- Secret scan: Zero hardcoded API keys or private keys found in `app/src/main/`.

## 2. Automated Tests Executed

| Suite | Command | Result |
|---|---|---|
| Android AI Studio JUnit 4 suite | `./gradlew testDebugUnitTest -Pcapcraft.abis=arm64-v8a` | **21 passed, 0 failed, 0 skipped** (0.48s total) |
| — `AiRouterAndSecurityTest` | offline/disabled/consent guards, exponential backoff retry + fallback, discovery 401 propagation, quota exhaustion no-retry, coroutine cancellation, paid-model exclusion, vision routing, `maskKey`, AES-256-GCM encrypt/decrypt + tamper rejection, `ImageUploadPolicy` | **10 passed, 0 failed** |
| — `ProviderAdaptersTest` | Gemini header auth / free-tier & deprecation filter / `inline_data` / honest `"Usage unavailable"`, Groq `x-ratelimit-*` headers & 400 `response_format` retry & vision guard, NVIDIA 403 mapping, Cloudflare Account ID URLs & estimated tokens | **6 passed, 0 failed** |
| — `TemplateAndStorageTest` | `TemplateSchemaEngine` valid fence extraction + `capcraft-template` bundle conversion, unsupported effect/version/malformed JSON/>100 slots rejection, `<script>` sanitization, `AiPrompts.parseImageAnalysis`, `AiUsageTracker`/`AiResultStore` disk persistence, `JsonCodec` unicode/depth guards | **5 passed, 0 failed** |
| `concat-vision` Rust unit tests (from v0.2.0-beta, unchanged crate) | `cargo test -p concat-vision --lib` | **58 passed, 0 failed, 1 ignored** |
| Android ARM64 release Rust build | `:app:cargoBuildDebug`, `:app:cargoBuildRelease` | **Passed** |
| Kotlin Compose compilation | `:app:compileDebugKotlin`, `:app:compileReleaseKotlin` | **Passed** (0 errors) |
| Release R8 minification & Lint Vital | `:app:minifyReleaseWithR8`, `:app:lintVitalRelease` | **Passed** |
| APK signature & manifest check | `apksigner verify`, `aapt2 dump badging` | **Passed** |

## 3. Not Yet Tested on Physical Hardware / Live Cloud Endpoints

Because verification ran on a headless Linux VM without an attached Android 15 phone or user API keys:
- Live end-to-end HTTPS calls against real Google Gemini, Groq, NVIDIA NIM, and Cloudflare Workers AI keys (all adapter/router tests use deterministic mocked `HttpTransport`).
- On-device `AndroidKeyStore` hardware key generation/encryption on Android 15 silicon (pure JVM test verified the shared `AesGcmEnvelope` cipher logic).
- On-device gallery picker, EXIF rotation, and visual Compose UI touch/keyboard behavior across all 9 AI Studio screens and the fixed 5-tab `BottomBar`.
- Rust `importTemplateBundle()` round-trip test against an AI-generated `PortableTemplate` file on device.
- Physical `MediaCodec` H.264/H.265 export benchmarking, 6 GB RAM trim behavior, and ONNX runtime latency on ARM64 hardware.
- Rust host tests in `capcraft-android/src/tests.rs` were not re-run in this turn.

## 4. Environment Note During Gradle Build

`repo.maven.apache.org` returned HTTP 429 on this VM's shared NAT IP. Dependencies were resolved cleanly using Google's official Maven Central mirror (`https://maven-central.storage-download.googleapis.com/maven2/`) via a temporary scratch `--init-script` outside the repository.

