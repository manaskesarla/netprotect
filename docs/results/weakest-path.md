# Weakest path score (step 11)

**Status: works on the sample houses, in a desktop browser and in the app on the Android 15 emulator. It has not been timed or tried on a real phone, and its detection chances are assumptions.**

The score estimates the chance of being noticed. It compares layouts and does not guarantee safety.

## How it works

- **Weakest path** on the house plan. Choose the ways in that can be used and up to three rooms to protect.
- The floor is a map of 25 cm squares. A route passes between rooms only through a door or window.
- Every door and window counts as closed, so opening it takes its "seconds to open". Cameras don't see through closed doors.
- Cameras give 60% per second up to 2 m, falling to 10% at their range. A vibration sensor gives 90% each time its opening is used.
- Outside a way in, only a sensor on it can notice anything.
- The home's score is the lowest score among the protected rooms.
- **Suggest a better layout** tries each camera along the walls, in 15° steps. A move is suggested only if it raises the lowest score.
- **Current status** leaves out phones that aren't working at that moment.
- The result is saved for the owner only (`households/{householdId}/private/weakest`) and marked out of date when the house or a position changes. Nothing is put in notifications.

## Checked (2026-12-23 and 24)

- Unit tests: the four worked examples, routes using real openings and staying off furniture, a longer route that is less watched, two ways in, no route, added sensors never lowering the score, and 30 random small maps compared with trying every route.
- The five-room home is calculated in under 2 seconds on the development computer.
- Access rules: only the owner can read or write the result. Other members, paired phones, strangers and signed-out users are refused.
- Headless Chrome at phone size: the messages for no room and no way in, a score, a saved result coming back, saving a suggested move, and the out of date warning.
- Android 15 emulator: a score worked out in the app, saved, shared with the household and shown again after reopening.
- All device tests on the Android 15 emulator: 22 passed and 1 failed. The failure, in the test that removes a phone while it records, was "removeObserver must be called on the main thread". It passed 5 times when run again on its own, and the cause is not known.

## Still to check

- The time taken on the viewer phone, above all for a suggestion.
- "Current status" with real phones.
- The Android 7.0 emulator.

## Limits

- A suggestion can raise the lowest score and still show less of the floor. Both numbers are shown before saving.
- Only one phone is moved at a time. If several rooms are unwatched, there may be no suggestion.
- Where two protected rooms tie for the lowest score, a move that helps only one of them is not suggested.
- A way in that was drawn by hand is named after its room, such as "Window into Bedroom".
- Camera chances are treated as independent, which they aren't always.
- The path is shown on the floor plan. The 3D simulation is step 12.
