# Step 0: Foundations

**Goal:** choose the tools, test the riskiest idea on real old phones, and create a project every later step can build on.

- **Needs:** nothing
- **Used by:** every step
- **Technology:** Kotlin, Jetpack Compose, Firebase, TypeScript, Vite, GitHub Actions

## What you will have at the end

- An Android app that opens on your oldest supported phone
- An empty 3D web project that runs in a browser
- A test cloud project, sample data and automatic checks
- Written results showing what your old phones can handle

## Proposed technology

| Part | Choice |
|---|---|
| Android app | Kotlin and Jetpack Compose |
| Camera | CameraX |
| Video encoding | Android MediaCodec and MediaMuxer |
| Data on the phone | Room |
| Accounts and shared data | Firebase Authentication and Firestore |
| Server logic | Cloud Functions in TypeScript |
| Alerts | Firebase Cloud Messaging |
| Clips | Cloud Storage for Firebase |
| Live video | WebRTC and a TURN relay |
| Person detection | LiteRT or MediaPipe |
| 3D house and simulation | TypeScript and Three.js |
| Tests | JUnit, Vitest and the Firebase emulators |

## Project layout

```text
android/        Android app
house/          3D house, coverage, path scoring and simulation
functions/      Server logic
firebase/       Database and storage access rules
sample-data/    Safe test data
docs/           This plan and test results
```

## Tasks

### 0.1 List your phones

1. Create `docs/results/devices.md`.
2. For each phone, record its model, Android version, memory, free storage, and whether the camera, microphone, motion sensor, Wi-Fi and charging work.
3. Inspect each battery. If a phone is swollen, bent, leaking or unusually hot, stop using it and take it to a battery recycling point.
4. Name the weakest usable phone. It becomes the main test device.

**Check:** every phone has a planned job: camera, vibration sensor, viewer or unusable.

### 0.2 Choose the oldest Android version

1. Look up the current minimum Android version for each library in the table.
2. Compare the highest of those minimums with your device list.
3. Record the chosen version and which phones it excludes.

**Check:** the decision is written down with its reason.

### 0.3 Create the Android project

1. Create the project in `android/` with Kotlin and Compose.
2. Add packages for `account`, `pairing`, `recording`, `health`, `live`, `detection`, `clips`, `sensor` and `blackbox`.
3. Add a start screen with "Use as camera" and "Use as viewer" buttons.
4. Install it on the weakest phone.

**Check:** the app opens and both buttons respond.

### 0.4 Test the camera pipeline

This is the most important task. Build it as throwaway code.

1. Use CameraX with two outputs:
   - **Preview output:** goes to a hardware video encoder for recording.
   - **Analysis output, about 640 × 480:** goes to detection and live view.
2. Run recording alone for 30 minutes.
3. Add a small person detection model at 2 checks per second.
4. Add a WebRTC stream to another phone.
5. At each stage, record frame rate, dropped frames, memory, battery temperature and crashes.
6. If the phone struggles, reduce the load in this order: detection rate, live quality, recording resolution.

**Check:** `docs/results/camera-test.md` states the best stable settings for each phone. If none can do all three jobs together, decide what is paused during live view.

### 0.5 Create the web project

1. Create `house/` with TypeScript, Vite, Three.js and Vitest.
2. Show one box in 3D.
3. Load the built page inside an Android WebView, using files packaged with the app.

**Check:** the box can be rotated in a browser and on a viewer phone.

### 0.6 Set up the cloud test project

1. Create a Firebase project for testing only.
2. Set up local emulators for accounts, database, functions and storage.
3. Start with rules that deny all access.
4. Review current prices before enabling paid features, and set a budget alert. An alert does not cap spending.
5. Add private key files to `.gitignore`.

**Check:** the app connects to the emulators, and an unauthorised read is refused.

### 0.7 Create the sample data

1. Create every item listed in [sample data](../shared-contracts.md#sample-data).
2. Write a validator that checks each file against its format.
3. Use staged videos and made-up homes only.

**Check:** all good samples pass, and a deliberately broken one fails with a clear message.

### 0.8 Add automatic checks

1. On every push, build the Android app and run its tests.
2. Run the web, function and access rule tests.
3. Validate the sample data.

**Check:** a deliberately failing test blocks the build. Then remove it.

## Problems to expect

| Problem | Response |
|---|---|
| A phone can't provide both camera outputs | Lower their resolutions, then consider a sensor-only role |
| WebRTC has no official ready-made Android package | Choose an actively maintained build and record its version and licence |
| The model's licence is restrictive | Pick another before building on it |

## Not in this step

Real accounts, finished screens or polished recording.

## Done when

- [ ] The app opens on the oldest supported phone. (Checked on an Android 7.0 emulator only.)
- [ ] Camera test results exist for the weakest phone. (See [camera-test.md](../results/camera-test.md).)
- [x] Tool versions and licences are recorded.
- [x] Sample data passes validation.
- [x] Automatic checks pass.
- [x] The repo contains no secrets or real footage.

Still open elsewhere in this step: the [device list](../results/devices.md), the staged [video with a person](../../sample-data/videos/README.md), a video reaching a viewer, and a real Firebase project with a budget alert.
