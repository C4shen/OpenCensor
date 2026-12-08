# Third-Party Models and Dependencies

This document lists the bundled machine learning models and primary open-source / third-party libraries used by **OpenCensor**, together with their licenses and verified checksums.

---

## 1. Bundled Pre-Trained Models (`app/src/main/assets/`)

| Asset | Model / Origin | License | SHA-256 |
| :--- | :--- | :--- | :--- |
| `centerface.onnx` | [Star-Clouds/CenterFace](https://github.com/Star-Clouds/CenterFace) face & landmark detector | MIT License | `E50C58B64599F94A343AC1DC58FA4902635C2E1939B316AFB39142C39C99B22E` |
| `face_detection_yunet_2026may.onnx` | [opencv/opencv_zoo](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet) YuNet face detector (Copyright (c) 2020 Shiqi Yu) | MIT License | `EBAFCE4E3C118D6554634BE5C27AB333B4C047A9A8C3FAF1D7CF93101C22F0F0` |
| `magic_touch.tflite` | [Google MediaPipe Interactive Segmenter](https://github.com/google-ai-edge/mediapipe) (`point2mask_objects_512x512`) | Apache License 2.0 | `E24338A717C1B7AD8D159666677EF400BABB7F33B8AD60C4D96DB4ECF694CD25` |

---

## 2. Core Libraries

| Dependency | License | Notes |
| :--- | :--- | :--- |
| `com.microsoft.onnxruntime:onnxruntime-android` (`1.20.0`) | MIT License | Executes `centerface.onnx` and `face_detection_yunet_2026may.onnx` |
| `org.opencv:opencv` (`4.13.0`) | Apache License 2.0 | Sparse Pyramidal Lucas-Kanade (KLT) optical flow and RANSAC motion estimation |
| `org.tensorflow:tensorflow-lite` (`2.17.0`) | Apache License 2.0 | Runs `magic_touch.tflite` on CPU |
| `androidx.media3:*` (`1.5.0`) | Apache License 2.0 | ExoPlayer preview, hardware-accelerated Transformer & GL effect export |
| `androidx.*`, Jetpack Compose, `kotlinx.*` | Apache License 2.0 | UI, lifecycle, coroutines, serialization, DataStore |

### FOSS Compatibility
All application source code (`Apache-2.0`), bundled ONNX/TFLite models (`MIT` / `Apache-2.0`), and runtime dependencies (`MIT` / `Apache-2.0`) are 100% open-source.
