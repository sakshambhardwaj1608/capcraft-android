# CapCraft Pro — Build & Installation Guide

CapCraft Pro builds on the upstream [CapCraft for Android](https://github.com/bearcraft-studios/capcraft-android) Rust + Kotlin/Jetpack Compose architecture (AGPL-3.0-or-later).

## Target Platform

- **Minimum Android**: Android 10 (API 29)
- **Target Android**: Android 16 (API 36), `compileSdk 37`
- **Primary Optimization Target**: Android 15, 6 GB RAM, ARM64 (`arm64-v8a`), 128 GB internal storage
- **Offline-first**: Core editing, templates, starter template (`December 2026 Romantic Memories`), bundled `selfie-segmentation.onnx`, and custom `.onnx` model inspection/testing all operate without internet access.

## Required Build Tools (Linux / Cloud CI / WSL2)

- JDK 17+ (JDK 21 recommended)
- Android SDK with `platforms;android-37.0` and `ndk;29.0.14206865`
- Rust toolchain pinned by `src/rust-toolchain.toml` (`1.93.1`)
- Rust target: `aarch64-linux-android`
- `cargo-ndk` v4.1.2 (`cargo install cargo-ndk --version 4.1.2 --locked`)
- System packages: `cmake`, `make`, `clang`, `libclang-dev`, `curl`, `xz-utils`, `unzip`
- Free disk space: ~10 GB

## One-Time Native Dependencies Setup

From `src/` (with `ANDROID_HOME` set):

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
sdkmanager "ndk;29.0.14206865" "platforms;android-37.0"

./scripts/sherpa-mobile.sh aarch64-linux-android
./scripts/ffmpeg-mobile.sh aarch64-linux-android
```

## Build Debug & Release APKs

```bash
cd src
eval "$(scripts/mobile-env.sh aarch64-linux-android)"
cd crates/capcraft-android/android

# Debug APK (applicationId: io.github.artcraftandroid.capcraft.debug)
./gradlew assembleDebug -Pcapcraft.abis=arm64-v8a --no-daemon

# Release APK (signed with CAPCRAFT_KEYSTORE if set, otherwise debug-signed)
./gradlew assembleRelease -Pcapcraft.abis=arm64-v8a --no-daemon
```

Output locations:
- Debug: `src/crates/capcraft-android/android/app/build/outputs/apk/debug/app-debug.apk`
- Release: `src/crates/capcraft-android/android/app/build/outputs/apk/release/app-release.apk`

For F-Droid / unsigned release builds, append `-Pcapcraft.unsigned=true`.

## Signed Release Build

Set these environment variables before running `assembleRelease`:

```bash
export CAPCRAFT_KEYSTORE=/path/to/release.p12
export CAPCRAFT_KEYSTORE_PASSWORD=...
export CAPCRAFT_KEY_ALIAS=...
export CAPCRAFT_KEY_PASSWORD=...
```

## Mobile-Friendly Development Workflow

1. Edit Kotlin UI, template JSON, or documentation directly on Android (e.g., via Termux + git or GitHub web editor) or push to a branch.
2. Trigger the existing GitHub Actions workflow (`.github/workflows/release.yml`) via **Actions → Release → Run workflow** to compile FFmpeg (cached), Rust (`libcapcraft_android.so`), UniFFI bindings, and the ARM64 APK in the cloud.
3. Download the APK artifact onto the Android phone and install it (enable "Install unknown apps" for your browser/files app).

## Installing via ADB

```bash
adb install -r src/crates/capcraft-android/android/app/build/outputs/apk/debug/app-debug.apk
# or
adb install -r src/crates/capcraft-android/android/app/build/outputs/apk/release/app-release.apk
```

## License

CapCraft Pro preserves the original **AGPL-3.0-or-later** license obligations (`LICENSE`, `NOTICE`, `THIRD_PARTY_NOTICES.md`, `src/crates/capcraft-android/NOTICE.md`).
