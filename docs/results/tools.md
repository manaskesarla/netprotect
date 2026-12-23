# Tool versions and licences

Checked on 2026-12-22.

## Build tools

| Tool | Version |
|---|---|
| Android Gradle Plugin | 9.5.3 |
| Gradle | 9.9.4 |
| Kotlin | 2.5.0 |
| JDK for the Android build | 21 |
| JDK for the Firebase emulators | 25 |
| Android compile / target / minimum SDK | 37.2 / 37 / 24 |
| Node.js | 24 |

## Libraries and model

| Name | Version | Used for | Licence |
|---|---|---|---|
| AndroidX (Compose, Activity, Core, WebKit) | see `android/gradle/libs.versions.toml` | App | Apache 2.0 |
| CameraX | 1.7.0 | Camera | Apache 2.0, with BSD 3-Clause parts |
| Firebase Android SDK | BoM 35.3.0 | Accounts and database | Apache 2.0. It also pulls in Google Play services, under the Android SDK licence. |
| AndroidX Lifecycle / Kotlin coroutines for Play services | 2.11.1 / 1.11.0 | App | Apache 2.0 |
| ZXing core | 3.5.3 | QR codes | Apache 2.0 |
| Room / KSP | 2.8.5 / 2.3.16 | Recording index | Apache 2.0 |
| LiteRT | 2.5.0 | Running the model | Apache 2.0 |
| `io.github.webrtc-sdk:android` | 150.7871.10 | Live video | BSD 3-Clause |
| Cloud Storage for Firebase | From the Firebase BOM | Clips | Apache 2.0 |
| AndroidX WorkManager | 2.12.0 | Uploads that survive restarts | Apache 2.0 |
| AndroidX Media3 (ExoPlayer) | 1.11.2 | Playback | Apache 2.0 |
| Firebase Cloud Messaging | From the Firebase BOM | Person alerts | Apache 2.0 |
| SSD MobileNet v1 (COCO, quantised, 2018_06_29) | - | Person detection | Apache 2.0 |
| Three.js | 0.188.0 | 3D house | MIT |
| Vite / Vitest | 8.4.5 / 5.1.2 | Web build and tests | MIT |
| TypeScript | 7.1.2 | Web and functions | Apache 2.0 |
| Ajv | 8.20.0 | Sample data checks | MIT |
| firebase-functions / firebase-admin | 7.4.1 / 14.7.0 | Server | MIT / Apache 2.0 |
| firebase-tools | 16.0.1 | Emulators | MIT |

The model comes from `https://storage.googleapis.com/download.tensorflow.org/models/tflite/coco_ssd_mobilenet_v1_1.0_quant_2018_06_29.zip`.

WebRTC has no official ready-made Android package. This build was chosen because it is actively maintained.
