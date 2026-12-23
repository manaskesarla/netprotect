# Step 3: Continuous recording

**Goal:** a phone records like CCTV from the moment Start is pressed until Stop is pressed.

- **Needs:** [step 0](00-foundations.md)
- **Used by:** steps 4-7 and 14
- **Technology:** CameraX, MediaCodec, MediaMuxer, foreground service, Room

This step works on one phone, with no account or internet.

## How recording works

```text
Camera -> Preview output  -> Video encoder -> 10-second files -> Phone storage
       -> Analysis output -> Used later by detection and live view
```

One video encoder feeds the files. Step 14 will reuse the same encoded video, so the phone doesn't encode it twice.

## Starting settings

| Setting | Value |
|---|---|
| Resolution | 1280 × 720, or 640 × 480 on weak phones |
| Frame rate | 15 per second |
| Video rate | 1 Mbps |
| Full picture, or keyframe, interval | 1 second |
| File length | 10 seconds |
| Storage reserve | The larger of 2 GB or 10% of total storage |
| Audio | Off |

Change these using the results from step 0.

## Tasks

### 3.1 Ask for permissions

1. Explain camera and notification access before asking.
2. Declare the foreground service as a camera service.
3. Handle refusal, including "Don't ask again".

**Check:** Start never fails silently because of a missing permission.

### 3.2 Create the recording service

1. Start it when the user presses Start while the app is open.
2. Show a permanent notification with the phone name, recording time and Stop.
3. Use these states: `idle`, `starting`, `recording`, `stopping` and `error`.
4. Ignore a second Start or Stop while the first is being processed.

**Check:** rapidly tapping Start and Stop never creates two recordings.

### 3.3 Connect the camera to the encoder

1. Send the CameraX Preview output to the encoder.
2. Check which video formats and sizes the phone supports.
3. Reconnect if another app takes the camera or it fails briefly.
4. Save the correct rotation with the video.

**Check:** recorded video is upright and plays for one minute.

### 3.4 Save 10-second files

1. Start each file on a keyframe so it can play by itself.
2. Write to a temporary filename, then rename it once it is complete.
3. Switch files without restarting the camera or encoder.
4. Store the video in the app's private folder.

**Check:** a visible timer has no missing section across 20 joined files.

### 3.5 Keep a local index

Create a Room table with the filename, start and end time, size, resolution and `protected` flag. `protected` temporarily prevents deletion while step 7 creates a clip.

1. Add a row when a file is completed.
2. On startup, compare the table with the folder.
3. Remove unfinished files and repair missing rows.

**Check:** the index is correct after the app is forced to close.

### 3.6 Delete old footage safely

1. Check free storage before every new file.
2. When it falls below the reserve, delete the oldest unprotected files.
3. Stop with a clear warning if there is still not enough space.
4. Show the estimated hours of footage the phone can hold.

**Check:** use a small test limit and confirm the oldest footage goes first.

### 3.7 Show the recording screen

1. Show a red indicator, the word "Recording" and the elapsed time.
2. Dim the screen after 30 seconds.
3. Let the screen turn off while recording continues.
4. Require confirmation before Stop.

**Check:** the notification still shows recording when the screen is off.

### 3.8 Recover from problems

1. Restart the encoder after a recoverable error, up to three times in a minute.
2. Remember that the user wanted recording to continue.
3. After a phone restart or a background stop, show "Tap to resume". Modern Android can block apps from starting the camera in the background.
4. Help the user turn off battery restrictions for NetProtect.

**Check:** test a crash, restart, phone call, charger removal and Wi-Fi loss.

## Tests

- Unit tests for state changes, storage limits and deletion order
- A 1-hour test for each phone, then a 24-hour test on the weakest
- Screen on and off, charging and unplugged, Wi-Fi on and off
- A forced app stop in the middle of a file

Record gaps, temperature and storage use in `docs/results/recording.md`.

## Not in this step

Cloud upload, live view and person detection.

## Done when

- [ ] The weakest camera phone records for 24 hours with its screen off. (Needs a real phone.)
- [x] Wi-Fi or charger loss doesn't stop recording. (Simulated on an emulator.)
- [x] A crash loses no more than one 10-second file.
- [x] Full storage deletes old footage first. (Unit tests with a pretend disk.)
- [x] Recording is always clearly shown.

Results: [recording.md](../results/recording.md). Checked on an emulator, not on a real phone.
