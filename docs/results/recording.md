# Continuous recording (step 3)

**Status: checked on an emulator only.** The 1-hour test on each phone and the 24-hour test on the weakest are not done, so there is nothing yet about heat, battery or real storage use.

## Android 15 emulator, 2026-12-23

It recorded at 640x480 (the emulator has little memory), 15 frames a second, a keyframe every second.

| Check | Result |
|---|---|
| Screen off, airplane mode and charger unplugged for 3 minutes | Kept recording: 18 files in 180 seconds |
| 22 files joined | 212.3 s of video over 212.4 s of clock time. Largest gap 12 ms, largest overlap 10 ms. |
| Picture | Upright |
| App crash in the middle of a file | Only that file was lost. "Tap to resume" appeared. |
| Phone restart | "Tap to resume" appeared |
| Camera and notification access refused | Start explains why and offers the app's settings |
| Owner removes a paired phone while it records | Recording stops, and the phone asks whether to delete its recordings |
| Another camera app opened | Recording carried on. A real takeover of the camera was not produced. |

Storage cleanup, the restart limit and index repair are covered by unit tests. The disk was never actually filled.

## Android 7.0 emulator

Not tested. Its software video encoder crashes on camera input, and the recording device tests are skipped there.

## Still to do on real phones

| Phone | Test | Gaps | Max battery °C | Storage used | Notes |
|---|---|---|---|---|---|
| | 1 hour | | | | |
| Weakest | 24 hours, screen off | | | | |

Also check a phone call, real charger removal and real Wi-Fi loss. Stop at once if a phone swells or becomes too hot to hold.

## Where the footage is

In the app's private folder, in files named `seg_<start time in ms>.mp4`. There is no playback screen yet. From a debug build:

```sh
adb shell run-as com.netprotect.app ls files/recordings
```
