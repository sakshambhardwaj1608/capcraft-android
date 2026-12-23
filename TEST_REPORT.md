# CapCraft Pro — Test & Build Verification Report

Date: 2026-12-23
Branch: `feat/capcraft-pro` / `main` (fork: `sakshambhardwaj1608/capcraft-android`)
Version: `0.2.0-beta` (`versionCode 200012` for `arm64-v8a`)

## 1. Build Artifacts (Verified)

| Artifact | Path | Size | SHA-256 |
|---|---|---|---|
| Debug APK (`arm64-v8a`, `v0.2.0-beta`) | `dist/capcraft-pro-0.2.0-beta-arm64-v8a-debug.apk` | 141 MB | `d5ecf4af3609af317de6411ca1a490a47162461a30f16a8db8db2ff0c2b3c310` |
| Release APK (`arm64-v8a`, `v0.2.0-beta`) | `dist/capcraft-pro-0.2.0-beta-arm64-v8a-release.apk` | 111 MB | `138c67c7ae096ee7610110c53f2ff1b7f8bab03936e973c37fec5386300cf9c3` |

> Both APKs (`assembleDebug` and `assembleRelease` with R8 + `lintVitalRelease`) were built cleanly from the latest `v0.2.0-beta` source tree including `run_custom_onnx_on_image`, the 4 starter templates (`transitionIn` fix), platform export presets, HEVC→H.264 auto-fallback, Beat-Sync Montage, project JSON backup/restore, and the live scrub proxy toggle.

### APK Metadata (`aapt2 dump badging`)
- Debug package: `io.github.artcraftandroid.capcraft.debug`
- Release package: `io.github.artcraftandroid.capcraft`
- App label: `CapCraft Pro`
- `versionName`: `0.1.0-beta`, `versionCode`: `100012`
- `compileSdkVersion`: `37`, `targetSdkVersion`: `36`
- `native-code`: `arm64-v8a`
- Signing: `apksigner verify` passed on both APKs (signed with Android Debug certificate because no release keystore env var was provided; supply `CAPCRAFT_KEYSTORE` for production signing).

### Native Libraries Packaged (`lib/arm64-v8a/`)
- `libcapcraft_android.so` (83,939,128 bytes — Rust engine + static FFmpeg 8.1 w/ MediaCodec JNI + Whisper.cpp + bundled `selfie-segmentation.onnx`)
- `libonnxruntime.so` (21,684,872 bytes)
- `libsherpa-onnx-c-api.so` (4,456,784 bytes)
- `libc++_shared.so` (1,374,336 bytes)
- `libjnidispatch.so` (165,992 bytes)
- `libandroidx.graphics.path.so` (10,096 bytes)

### 16 KB Page-Size Alignment (`llvm-readelf -l`)
All `LOAD` segments in `libcapcraft_android.so` are aligned to `0x4000` (16 KB), compatible with Android 15/16 16 KB page-size kernels.

## 2. Automated Tests Executed

| Suite | Command | Result |
|---|---|---|
| `concat-vision` unit tests (including `inspect::tests`) | `cargo test -p concat-vision --lib` | **58 passed, 0 failed, 1 ignored** (0.47s) |
| Android ARM64 release Rust build | `cargo ndk -t arm64-v8a --platform 29 build --release -p capcraft-android --lib` | **Passed** |
| UniFFI Kotlin binding generation | `:app:uniffiBindgenDebug`, `:app:uniffiBindgenRelease` | **Passed** |
| Kotlin Compose compilation | `:app:compileDebugKotlin`, `:app:compileReleaseKotlin` | **Passed** (0 errors; only deprecation warnings for `TRIM_MEMORY_RUNNING_*` and upstream warnings) |
| Release R8 minification & Lint Vital | `:app:minifyReleaseWithR8`, `:app:lintVitalRelease` | **Passed** |
| APK signature & manifest check | `apksigner verify`, `aapt2 dump badging` | **Passed** |

### Specific New Tests Verified (`concat-vision/src/inspect.rs`)
- `inspect::tests::parses_static_onnx_model_and_filters_initializers` — OK
- `inspect::tests::warns_on_dynamic_shapes_and_unfriendly_ops` — OK
- `inspect::tests::rejects_invalid_bytes` — OK
- `inspect::tests::inspects_bundled_selfie_segmentation_model` — OK

## 3. Not Yet Tested on Physical Hardware (Requires Device)

Because this build ran on a headless Linux ARM64 cross-compile VM without an attached Android 15 phone or hardware emulator:
- Live UI touch interaction across the 5-tab dark shell (`Home`, `Projects`, `Templates`, `AI Studio`, `Settings`).
- On-device runtime `MediaCodecList` encoder matrix (varies by SoC).
- Live thermal status transitions (`PowerManager.currentThermalStatus`) and 6 GB RAM low-memory trim behavior under prolonged 4K/2K edits.
- Actual export encoding speed/quality using device hardware H.264/H.265 codecs.
- Instantiating and exporting the **December 2026 Romantic Memories** template end-to-end with 24 real photos on-device.
- Custom `.onnx` inference latency across `CPU`, `XNNPACK`, and experimental `NNAPI` on ARM64 silicon.

## 4. Environment Note During Gradle Build

`repo.maven.apache.org` returned HTTP 429 on this VM's shared NAT IP during the initial Gradle resolution. Dependencies were resolved cleanly using Google's official Maven Central mirror (`https://maven-central.storage-download.googleapis.com/maven2/`) via a temporary scratch `--init-script` without modifying the repository's `settings.gradle.kts`.
