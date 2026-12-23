# Step 10: Fog of war

**Goal:** make blind spots obvious and show when a phone failure creates a new one.

- **Needs:** [step 9](09-coverage-map.md), and [step 4](04-phone-health.md) for real phone status
- **Used by:** step 16
- **Technology:** TypeScript, Three.js, Firestore

Build it first using a sample house and a replay of sample health reports.

## What the user sees

| State | Look | Example label |
|---|---|---|
| Seen now | Clear | "Seen by Hallway phone" |
| No longer seen | Slowly darkens for 10 minutes | "Last seen 6 minutes ago" |
| Never covered | Dark with a pattern | "No camera covers this area" |

"Seen" means a working camera is pointed at the area. It does not mean the area is safe.

## Tasks

### 10.1 Decide whether a camera is working

1. Combine device placement with its latest health report.
2. Count it as working only when it is online, recording and not overheated.
3. Ignore vibration phones, because they can't see an area.
4. Treat missing health information as not working.

**Check:** test every combination of online, recording and overheated.

### 10.2 Work out each square's state

1. If any working camera covers it, mark it as seen now.
2. Otherwise, find the latest time any camera covering it was working.
3. If there is one, calculate the time since then.
4. If no camera has ever covered it, mark it as never covered.

**Check:** a square covered by two cameras stays clear when one stops.

### 10.3 Remember when areas were last seen

1. Save each camera's last working time.
2. Save the coverage layout used at that time.
3. When a phone is moved, don't claim that its new area was seen earlier.
4. Keep this history when the app restarts.

**Check:** moving an offline phone doesn't clear or change old fog.

### 10.4 Calculate the fog

Use this formula, with a maximum of 1:

```text
fog strength = minutes since last seen / 10
```

Use full fog for areas that were never covered.

**Check:** strength is 0 at 0 minutes, 0.5 at 5 minutes and 1 after 10 minutes.

### 10.5 Draw it in 3D

1. Join neighbouring squares with the same state into larger shapes.
2. Draw a transparent layer just above the floor.
3. Add a pattern for areas that were never covered.
4. Fade smoothly between states.
5. Keep walls and room names readable.
6. Turn off animation if the phone is set to reduce motion.

**Check:** the five-room sample stays smooth while fog changes.

### 10.6 Explain the fog

1. Tapping a square shows its room, state and last seen time.
2. Name any stopped camera and why it stopped.
3. Add a short room summary: "Kitchen: 40% has no camera view".
4. Add a list view for people who can't use the 3D view.

**Check:** the list and 3D view always report the same information.

### 10.7 Suggest a phone move

1. Find the largest uncovered area, giving extra importance to entry points.
2. Try each working phone at likely wall and shelf positions, turning it in 15° steps.
3. Calculate total coverage for each option.
4. Subtract any useful area that the move would uncover.
5. Suggest the best move only if it improves total coverage by at least 5%.
6. Preview it before saving.

**Check:** the suggestion never makes total coverage worse. If nothing helps, the app says so.

### 10.8 Connect real phones

1. Listen for health and placement changes.
2. Combine quick changes over one second.
3. Show "Status may be old" when the viewer itself is offline.
4. Keep a sample mode for the demo.

**Check:** turning off a real camera changes the fog after step 4 marks it offline.

### 10.9 Add replay

1. Load a sequence of sample health reports.
2. Add play, pause and speed controls.
3. Label it clearly as a simulation.

**Check:** replaying the same file always gives the same result.

## Tests

- Fixed-clock tests at 0, 5, 10 and 20 minutes
- Overlapping cameras, moved phones and missing reports
- Viewer offline, reconnecting and restarted
- Screens tested without relying on colour

## Not in this step

Finding people, predicting intruder routes or automatically moving a phone.

## Done when

- [x] Turning off a sample camera starts the correct fog.
- [x] Areas seen by another working camera stay clear.
- [x] Restarting keeps the last seen times.
- [x] Phone move suggestions improve coverage.
- [x] Every fog state is understandable without colour.

See [the results](../results/fog-of-war.md).
