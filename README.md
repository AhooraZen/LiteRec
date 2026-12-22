# LiteRec

A lightweight Android screen recorder and video compressor built around zero-copy hardware encoding and a small Rust core.

Stock recorders on many phones (Samsung's included) burn too much CPU, lock you out of bitrate and GOP controls, and produce bloated files. LiteRec skips the bloat: it feeds a `VirtualDisplay` straight into the hardware `MediaCodec` input surface, lets you tune codec/bitrate/GOP directly, and stays out of your way.

## Features

- **Hardware H.265 (HEVC) and H.264 (AVC):** Prefers hardware encoders from `MediaCodecList` with long GOP support (10s default) and tuned VBR/CBR/CQ profiles.
- **Rust native core (`libliterec_core.so`):** Handles PCM-16 dual audio mixing with soft clipping, screen-content bitrate estimation, compressor target-size solving, and block dimension alignment. Falls back to matching Kotlin math if the native library is absent.
- **Built-in video compressor:** GPU-scaled (`EGL14`/`GLES2`) transcoding with `MediaExtractor` -> hardware decoder -> hardware encoder -> `MediaMuxer`. Supports target MB solving, custom bitrate, resolution/FPS scaling, and keeping, re-encoding, or stripping audio.
- **Floating control pill:** Optional draggable overlay (enabled by default) with a live timer, pause/resume, stop, edge-snap animation, and adjustable opacity and scale.
- **Root mode and standard mode:** Root mode can skip the Android 15 screen capture consent dialog and toggle `show_touches`. Standard mode works without root using the regular `MediaProjection` prompt. Both can be switched anytime in Settings.
- **Audio capture:** None, internal (`AudioPlaybackCapture`), mic (`AudioRecord`), or both mixed together with separate gain sliders.
- **Bilingual UI (English and Persian RTL):** Follows system language or switches live between English and Persian. Numbers, bitrates, resolutions, and timers use LTR isolation so Persian layouts stay readable.
- **Material 3 Expressive:** Dynamic color on Android 12+ with a tonal fallback palette, edge-to-edge layout, and Quick Settings tile support.

## Hardware notes

- Primary development target: **Exynos 7885 running Android 15** (uses `OMX.Exynos.HEVC.Encoder` and `OMX.Exynos.AVC.Encoder` when available, with `VirtualDisplay.Callback` registered before capture).
- General compatibility: **Android 10+ (`minSdk 29`)**, targeting `arm64-v8a` and `armeabi-v7a`.
- Recordings and compressed videos are saved via `MediaStore` under `Movies/LiteRec/`.

## Download

Prebuilt APKs are uploaded as GitHub Actions artifacts on every push to `main` and attached to GitHub Releases on `v*` tags. The CI workflow signs with the debug keystore when no release keystore environment variables are configured, so artifacts install directly.

## Build from source

### Prerequisites

- JDK 17
- Android SDK (API 36 platform, build-tools 35.0.0) and NDK `27.2.12479018`
- Gradle 8.11.1+
- Rust stable with Android targets and `cargo-ndk`:

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi
cargo install cargo-ndk
```

### Build steps

1. Run Rust unit tests:

```bash
cargo test --manifest-path rust/Cargo.toml
```

2. Compile the Rust JNI library into `app/src/main/jniLibs/`:

```bash
mkdir -p app/src/main/jniLibs
cargo ndk -t arm64-v8a -t armeabi-v7a -o app/src/main/jniLibs build --release --manifest-path rust/Cargo.toml
```

3. Build the release APK:

```bash
gradle assembleRelease
```

The APK lands at `app/build/outputs/apk/release/app-release.apk`.

To sign with your own keystore, set `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` before running Gradle.

## Project layout

- `rust/` - Native core library (`literec_core`) for audio mixing and bitrate math.
- `app/src/main/java/com/ahoura/literec/core/` - JNI bridge and Kotlin fallback.
- `app/src/main/java/com/ahoura/literec/encoder/` - Hardware encoder selection, screen recorder, and audio capture.
- `app/src/main/java/com/ahoura/literec/compressor/` - GPU-scaled video compressor.
- `app/src/main/java/com/ahoura/literec/service/` - Foreground recording service and Quick Settings tile.
- `app/src/main/java/com/ahoura/literec/overlay/` - Floating control pill.
- `app/src/main/java/com/ahoura/literec/ui/` - Compose screens and theme.

## License

Licensed under the BSD 3-Clause License. See [LICENSE](LICENSE) for the full text.
