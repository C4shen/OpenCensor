<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" height="96" alt="OpenCensor logo" />

# OpenCensor

**Privacy-first Android video & photo editor — blur, pixelate, or mask faces and moving objects 100% offline.**

![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?style=flat-square&logo=android&logoColor=white)
![Offline](https://img.shields.io/badge/Privacy-100%25%20Offline%20%E2%80%A2%20No%20Internet-1f6feb?style=flat-square)
![Languages](https://img.shields.io/badge/Languages-14%20Locales-6e40c9?style=flat-square)
![License](https://img.shields.io/badge/License-Apache--2.0-blue?style=flat-square)

</div>

---

> [!NOTE]
> **Built for strict privacy:** OpenCensor declares **no `INTERNET` permission** in `AndroidManifest.xml`, disables cloud backups (`android:allowBackup="false"`), and runs 100% open-source models and libraries locally on your phone (`MIT` / `Apache-2.0`). Your raw photos and videos never leave your device.

## Why OpenCensor?

Most mobile blur apps upload your media to remote servers, inject ad trackers, or lock HD video export behind paywalls. **OpenCensor** gives journalists, activists, parents, and everyday creators full timeline control over who and what stays hidden — completely offline and open source.

- **Zero network access:** Impossible to phone home or upload unredacted footage.
- **No proprietary ML SDKs:** Pure open-source stack (**ONNX Runtime**, **OpenCV**, **TensorFlow Lite**, **AndroidX Media3**, **Jetpack Compose**).
- **Selective redaction:** Keep everyone blurred *except* yourself or chosen subjects, or track arbitrary non-face objects like license plates, badges, and screens.

---

## See It in Action

<div align="center">

### Before vs. After Export
<img src="docs/media/opencensor_before_after.gif" width="780" alt="Side-by-side comparison showing original video on the left and OpenCensor blurred face plus pixelated microphone badge on the right" />

*Face tracked automatically (`Blur`) + microphone badge tracked via **Follow object** (`Mosaic`)*

<br />

### End-to-End Mobile Workflow
<img src="docs/media/opencensor_app_demo.gif" width="280" alt="OpenCensor mobile workflow: Detect faces, add manual Follow object mask, apply Blur, Mosaic, Emoji, and Solid styles, and open Export Video" />

</div>

### Screenshots

| 1. Detect Faces | 2. Follow Object | 3. Censor Styles | 4. Offline Export |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/01-detect-faces.png" width="175" alt="Detect faces screen showing tracked face area" /> | <img src="docs/screenshots/02-follow-object.png" width="175" alt="Manual microphone rectangle with Follow object tracking" /> | <img src="docs/screenshots/03-censor-styles.png" width="175" alt="Blur on face plus Emoji mask and style picker" /> | <img src="docs/screenshots/04-export.png" width="175" alt="Offline video export dialog" /> |

---

## Features

### 1. Automatic Face Detection & Keyframe Control
- **Two on-device face detectors:**
  - **CenterFace** (`centerface.onnx`) — higher recall on small, distant, or angled faces.
  - **YuNet** (`face_detection_yunet_2026may.onnx`) — significantly faster scanning.
- **Multi-face identity tracking** across video frames with tunable **Sensitivity** and **Accuracy** (every frame or custom frame interval).
- **Interactive filmstrip timeline** with playhead scrubbing, previous/next frame stepping, per-track keyframes (`Move`, `Scale`, `Rotate`), and selective exclusion.

### 2. Manual Areas & "Follow Object"
- Add **Circle**, **Rectangle**, or freehand **Draw** masks for license plates, badges, screens, or other objects.
- Use **Follow object** to automatically track an area across video frames (with optional automatic shape adaptation as objects move or turn).

### 3. Five Censor Styles & Presets
- **Blur**, **Mosaic (Pixelate)**, **Solid Color** (swatches, custom color picker, or eyedropper), **Emoji / Stickers**, and **Custom Image**.
- Fine-tune **Mask Shape** (`Oval` / `Box`), **Safety Margin**, and save reusable **Custom Presets**.

### 4. Supported Languages (`14`)
Supports Android 13+ per-app language preferences in:
**English**, **Deutsch**, **Español**, **Français**, **Português (Brasil)**, **Italiano**, **Polski**, **Türkçe**, **Українська**, **Русский**, **العربية**, **日本語**, **한국어**, and **简体中文**.

*(Want to improve wording in your language? Open an Issue or Pull Request modifying `app/src/main/res/values-<lang>/strings.xml`!)*

---

## Quick Workflow

1. **Load media** — Tap **Load file** (or share an image/video into OpenCensor).
2. **Detect or mark areas** — Run **Detect faces** or tap **+ Add** (`Circle`, `Rectangle`, `Draw`), adjust positions/keyframes, or run **Follow object**.
3. **Style & Export** — Tap **Continue**, pick **Blur / Mosaic / Solid / Emoji / Image**, and tap **Export** to save or share.

---

## Installation

- **APK Release:** Download the latest signed APK from the repository's **Releases** page on GitHub (requires Android **8.0 / API 26** or newer; default release targets `arm64-v8a`).
- **Build from Source:** See the developer instructions below.

---

## Building & Architecture (Developers)

### Prerequisites
- **JDK 17+** (tested with OpenJDK 17 / JetBrains Runtime 21)
- **Android SDK 35** (`minSdk 26`, `targetSdk 35`)

### Build & Test Commands

```bash
# Run JVM unit tests and Android Lint
./gradlew testDebugUnitTest lintDebug

# Build debug and instrumented test APKs (default ABI: arm64-v8a)
./gradlew assembleDebug assembleDebugAndroidTest

# Build with multiple ABIs (e.g., for x86_64 emulators)
./gradlew assembleDebug -PabiFilters=arm64-v8a,x86_64

# Run instrumented tests on a connected device/emulator
./gradlew connectedDebugAndroidTest
```

### Release Signing
Release builds (`./gradlew assembleRelease`) read signing credentials from either:
- Environment variables: `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`, or
- A git-ignored `keystore.properties` file in the root directory (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).

If neither is present, release builds fall back to the local debug keystore for local verification only.

<details>
<summary><strong>Architecture & Key Files</strong></summary>

- **Face Detection & Tracking:** [`OnnxPersonDetector.kt`](app/src/main/java/com/opencensor/app/domain/detector/OnnxPersonDetector.kt) (`centerface.onnx`, `face_detection_yunet_2026may.onnx`), [`MultiPersonTracker.kt`](app/src/main/java/com/opencensor/app/domain/detector/MultiPersonTracker.kt), [`VideoAnalysisManager.kt`](app/src/main/java/com/opencensor/app/domain/detector/VideoAnalysisManager.kt)
- **Object Following & Segmentation:** [`RegionFollowTracker.kt`](app/src/main/java/com/opencensor/app/domain/detector/RegionFollowTracker.kt), [`OpenCvKeypointBoxTracker.kt`](app/src/main/java/com/opencensor/app/domain/detector/OpenCvKeypointBoxTracker.kt), [`MediaPipeInteractiveSegmenterTracker.kt`](app/src/main/java/com/opencensor/app/domain/detector/MediaPipeInteractiveSegmenterTracker.kt) (`magic_touch.tflite`)
- **Preview & Hardware Export:** [`CensorFrameRenderer.kt`](app/src/main/java/com/opencensor/app/domain/render/CensorFrameRenderer.kt), [`PlaybackGlEffectBridge.kt`](app/src/main/java/com/opencensor/app/ui/player/PlaybackGlEffectBridge.kt), [`CensorGlEffect.kt`](app/src/main/java/com/opencensor/app/domain/render/CensorGlEffect.kt), [`VideoExportManager.kt`](app/src/main/java/com/opencensor/app/domain/render/VideoExportManager.kt)
- **Presets & Offline Drafts:** [`PresetRepository.kt`](app/src/main/java/com/opencensor/app/data/repository/PresetRepository.kt), [`EditorDraftStore.kt`](app/src/main/java/com/opencensor/app/data/repository/EditorDraftStore.kt)

</details>

---

## Licensing & Notices

- **License:** Licensed under the **Apache License 2.0** — see [LICENSE](LICENSE) and [NOTICE](NOTICE).
- **Third-Party Models & Libraries:** Bundled ML model licenses, SHA-256 checksums, and dependency notices are documented in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
