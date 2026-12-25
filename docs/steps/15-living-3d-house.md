# Step 15: Living 3D house

**Goal:** show people as simple moving figures in the 3D house.

- **Needs:** steps [5](05-live-view.md), [6](06-person-detection.md), [8](08-house-builder.md) and [9](09-coverage-map.md)
- **Used by:** step 16
- **Technology:** Kotlin, TypeScript, Three.js, WebRTC data messages

Build and test it first by replaying sample [person positions](../shared-contracts.md#person-position).

## How it works

```text
Person box in picture -> Bottom of box -> Position on floor -> Smooth movement -> 3D figure
```

The system estimates where a person's feet touch the floor. It does not build a 3D copy of the person or identify them.

## Tasks

### 15.1 Replay sample positions

1. Load a list of positions with times.
2. Place simple figures in the sample house.
3. Move them smoothly between positions.
4. Remove a figure 3 seconds after its last position.

**Check:** the same file always gives the same movement.

### 15.2 Calibrate a camera

1. Show a still camera picture beside the floor plan.
2. Ask the owner to tap four floor points in the picture and the same points on the plan.
3. Explain that points should be far apart and not all in one line.
4. Calculate the conversion from picture to floor, called a homography.
5. Ask for a fifth point to test it.
6. If the error is over 0.5 m, ask the owner to improve the points.

Before building this, add optional `calibration` data to the [device placement format](../shared-contracts.md#device-placement).

**Check:** use made-up points with a known answer before trying a real camera.

### 15.3 Keep calibration valid

1. Save the camera resolution and rotation used.
2. Adjust points if the same picture is resized.
3. Mark calibration as out of date if the phone moves or its view changes.
4. Until it is repaired, show only the person's room.

**Check:** moving a phone stops exact positions from being shown.

### 15.4 Turn a person into a floor position

1. Take the middle of the bottom edge of the person box.
2. Convert it using the calibration.
3. Reject positions outside the house, through a wall or beyond the camera's range.
4. If the box touches the bottom of the picture, assume the feet may be hidden.
5. For hidden feet, save the room with a `null` position.

**Check:** a half-hidden person isn't shown at a falsely exact position.

### 15.5 Follow movement

1. Match new positions with the closest recent track from the same camera.
2. Allow a match within about 1 m, adjusted for the time between checks.
3. Smooth small jumps without adding a long delay.
4. Start a new temporary ID when no track matches.
5. End a track after 3 seconds without a match.

**Check:** two people walking apart remain separate in the sample.

### 15.6 Combine cameras

1. Compare positions where camera views overlap.
2. Merge them if they are within 0.7 m and 1 second.
3. Give more importance to the more confident position.
4. Keep them separate if the match is uncertain.
5. When someone changes rooms, link tracks only if the time and connecting door make sense.

**Check:** one person in two views normally appears as one figure.

### 15.7 Send positions live

1. Send about two positions a second through a WebRTC data channel while a viewer has the house open.
2. Don't write every position to Firestore, because that would add needless cost.
3. Save a short list of positions with each event for replay.
4. Delete it when its event is deleted, and after 7 days at most.

**Check:** closing the 3D house stops the live position messages.

### 15.8 Show the figures

1. Use one simple figure style with no face, age or gender.
2. Show movement direction and a short trail.
3. Fade uncertain positions.
4. For room-only results, highlight the room instead of guessing a point.
5. Show "Live", "Delayed" or "Replay" clearly.
6. Open the best matching camera when a figure is tapped.

**Check:** old positions are never labelled as live.

### 15.9 Replay an event

1. Load the positions saved with an event.
2. Reuse the time controls from step 12.
3. Play the matching camera clip beside the house.
4. Keep both on the same clock.

**Check:** moving the time slider changes both to the same moment.

### 15.10 Measure real accuracy

1. Mark at least 10 floor points in a room.
2. Stand on each and record the distance between the real and shown positions.
3. Test near, far, side and partly hidden positions.
4. Repeat with two cameras.

**Check:** save all results in `docs/results/live-3d.md`, including failures.

## Problems to expect

| Problem | Response |
|---|---|
| A person is behind furniture | Show only their room |
| A wide camera bends the picture | Place calibration points across the area people use, and correct distortion if needed |
| Two people cross paths | Accept that temporary IDs may swap, and don't describe them as identities |
| Someone is on stairs or furniture | Show low confidence, because their feet aren't on the floor |

## Not in this step

Face recognition, body scanning, several floors or realistic 3D people.

## Done when

- [ ] Visible people are normally within 1 m at the marked points.
- [ ] One person normally appears once across two overlapping cameras.
- [ ] Movement appears within 2 seconds.
- [ ] Hidden or uncertain people aren't given false exact positions.
- [ ] A saved event can be replayed in 3D.

Built, but none of these is checked yet: they need real phones. See [the results](../results/live-3d.md).
