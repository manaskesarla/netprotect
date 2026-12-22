# Oldest supported Android version

**Decision: Android 7.0 (API 24).** Checked on 2026-12-22.

## Reason

The minimum for each library, read from the `AndroidManifest.xml` inside its published package:

| Library | Version checked | Minimum API |
|---|---|---|
| CameraX | 1.7.0 | 24 |
| Compose UI | 1.13.1 | 24 |
| AndroidX Core | 1.20.0 | 24 |
| AndroidX WebKit | 1.18.0 | 24 |
| Firebase Auth, Firestore, Messaging, Storage | BoM 35.3.0 | 24 |
| Activity | 1.13.1 | 23 |
| Room | 2.8.5 | 23 |
| LiteRT | 2.5.0 | 24 |
| WebRTC (`io.github.webrtc-sdk:android`) | 150.7871.10 | 21 |
| MediaPipe Tasks Vision | 1.5.0 | 28 |

The highest minimum is 24, leaving out MediaPipe.

**Person detection uses LiteRT, not MediaPipe.** MediaPipe 1.5.0 would drop every phone older than Android 9.

## Phones excluded

Phones on Android 6.0 or older. None of your phones has been listed yet, so check them against this in [devices.md](devices.md).
