# NetProtect 1.0.0 (draft, not released)

**Don't tag this yet.** The tag must be the version that passed the real-phone journeys and the 72-hour test, and neither has been run.

## Features

- Pair up to 5 old Android phones with a QR code.
- Continuous recording, phone health and offline alerts.
- Live view, person detection, and 7-day cloud clips.
- 3D house builder, coverage map, fog of war, weakest path and burglar simulation.
- Vibration phone for doors and windows.
- Black box: the last 30 seconds are held, sealed, by another phone.
- People shown as simple figures in the 3D house, live or replayed.
- Impact estimate.

## Known problems

- Never run on real phones; no accuracy, battery or long-run figures.
- No real Firebase project, so release builds can't sign in and no notification has been delivered.
- Someone hidden by furniture can be placed too far from the camera.
- One device test has twice failed in a full run with a Compose test-clock error and passed alone.

## Before tagging

1. Run every journey on real phones and record the results.
2. Run the 72-hour test and fix what it finds.
3. Rehearse the demo three times.
4. Run all checks, tag that exact commit, and turn off demo cloud services.
