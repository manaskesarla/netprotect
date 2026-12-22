# Camera pipeline test (task 0.4)

**Status: not done on a real phone.** The test app is built and was tried on emulators only. Emulators say nothing about frame rate, heat or battery on your phones.

## What the emulators showed (2026-12-22)

| Emulator | Run | Result |
|---|---|---|
| Android 15 | Recording, detection and live server together, about 2 minutes | 28.7 fps at 1024x768, 1 dropped frame, 2 detections a second at about 21 ms, about 110 MB memory. The MP4 is complete (123 s). |
| Android 7.0 | Recording only, and all three | Crashed. The emulator's own software H.264 encoder (`media.codec`) segfaulted. Check this on a real Android 7 phone. |

**Not tested:** video arriving on a viewer. No viewer was connected, because emulators can't reach each other for WebRTC media.

## Running it on a phone

```sh
cd android
./gradlew :camera-test:installDebug
adb shell pm grant com.netprotect.cameratest android.permission.CAMERA
adb shell am start -S -n com.netprotect.cameratest/.MainActivity --ez start true
```

Add `--ez detect true` for stage 2 and `--ez live true` for stage 3. For stage 3, install the app on a second phone on the same Wi-Fi, type the camera phone's address and tap **Watch as viewer**. The camera screen shows that address. The test stream has no sign-in, so use your own Wi-Fi.

Run each stage for 30 minutes with the app on screen and the phone on charge, tap **Stop**, then collect the log:

```sh
adb pull /sdcard/Android/data/com.netprotect.cameratest/files/results.csv
```

Stop at once if the phone swells or becomes too hot to hold.

## Results

| Phone | Stage | Record fps | Dropped | Detect per second | Live fps | Memory MB | Battery °C (max) | Crashes |
|---|---|---|---|---|---|---|---|---|
| | 1 record | | | | | | | |
| | 2 + detection | | | | | | | |
| | 3 + live view | | | | | | | |

**Best stable settings per phone:** not decided.

If a phone struggles, reduce in this order: detection rate, live quality, recording resolution. If no phone can do all three, record here what pauses during live view.

The test code is in `android/camera-test/`. Delete it once this file is filled in.
