# Step 6: Person detection and alerts

**Goal:** alert the owner when a person appears, without an alert for every shadow, pet or curtain.

- **Needs:** [step 2](02-qr-pairing.md) and [step 3](03-continuous-recording.md)
- **Used by:** steps 7, 13, 14 and 15
- **Technology:** CameraX analysis, LiteRT or MediaPipe, Firebase Cloud Messaging

It can be built using sample videos before it is connected to the camera.

## How it works

```text
Small camera frame -> Motion check -> Person model -> Several matches -> Event -> Alert
```

The motion check is cheap and runs often. The person model is heavier, so it runs only when needed.

## Starting settings

| Setting | Value |
|---|---|
| Motion check | 5 times a second at 160 × 120 |
| Person check after motion | 2 times a second |
| Extra check without motion | Every 30 seconds |
| Person confidence | 0.5 |
| Matches needed | 3 of the last 5 checks |
| Event ends | 10 seconds without a person |
| Repeat alert wait | 2 minutes per camera |

The extra check helps find someone standing still.

## Tasks

### 6.1 Prepare the test videos

1. Record at least 20 short staged clips with permission.
2. Include daylight, dim light, a partly hidden person, someone far away, pets, curtains and an empty room.
3. Write down when a person is visible in each.
4. Set aside a third of the clips. Use them only for the final test, not for changing settings.

**Check:** the labels are complete and no private footage is committed.

### 6.2 Choose a model

1. Compare two small ready-made models on the weakest phone.
2. Record speed, memory, download size, missed people and false alerts.
3. Check that the licence allows how you plan to publish the project.
4. Package the chosen model with the app, so detection works offline.

**Check:** the reason for the choice is written in `docs/results/detection.md`.

### 6.3 Build the motion check

1. Shrink each frame and turn it grey.
2. Compare it with a slowly changing background.
3. Ignore tiny changes.
4. Treat a sudden change across the whole picture as a possible light change. Run the person model once before deciding.
5. Reset the background if the phone moves.

**Check:** an empty, still room rarely starts the person model.

### 6.4 Build the person check

1. Resize and rotate the frame as the model expects.
2. Keep only results labelled as a person.
3. Convert each box back to camera picture coordinates.
4. Process one frame at a time and skip frames if the phone falls behind.

**Check:** boxes line up with people in portrait and landscape videos.

### 6.5 Turn detections into events

1. Start an event after three matches in five checks.
2. Use the first match as the start time.
3. Keep the highest confidence.
4. End the event after 10 seconds without a person.
5. Save the event on the phone first, then send it when online.
6. Create its ID on the phone so retries don't make duplicates.

**Check:** walking through the picture once creates one event.

### 6.6 Send alerts

1. Trigger a server function when a new person event arrives.
2. Check household membership before finding the viewer phones.
3. Send "Person seen in Hallway".
4. Open the event when the notification is tapped.
5. Add an option to hide the room name on the lock screen.
6. Still save events during the repeat alert wait.

**Check:** two quick visits create two events, but only one immediate notification.

### 6.7 Add controls

1. Add low, normal and high sensitivity.
2. Let the owner turn alerts off for one camera without stopping recording.
3. Let the owner mark an event as "Not a person".
4. Save that answer for measuring accuracy. Don't use footage for training without separate permission.

**Check:** each sensitivity maps to documented settings.

### 6.8 Protect weak phones

1. Slow detection when step 4 reports a hot phone.
2. Give recording priority over detection.
3. Show "Detection paused" to the owner if it stops.

**Check:** detection never causes a gap in recording.

## Measure accuracy

For the clips you set aside, record:

- people correctly found
- people missed
- false alerts per hour of empty or pet footage
- time from first appearance to notification

Report daylight and dim light separately. Don't claim the system will catch every intruder.

## Not in this step

Face recognition, tracking between cameras or identifying a named person.

## Done when

- [ ] The sample person video creates one event, and the empty one creates none. The empty one creates none; the person video hasn't been filmed.
- [ ] Accuracy is measured on at least 20 clips, with separate results for those set aside.
- [ ] A notification normally arrives within 10 seconds. Needs a real Firebase project.
- [x] Events created offline arrive once, without duplicates.
- [x] Recording stays reliable while detection runs. On an emulator.

See [the results](../results/detection.md).
