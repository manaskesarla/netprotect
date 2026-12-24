# Burglar simulation (step 12)

**Status: works on the sample houses, in a desktop browser and in the app on the Android 15 emulator. It has not been tried on a real phone, so smoothness is unmeasured.**

The score estimates the chance of being noticed. It compares layouts and does not guarantee safety.

## How it works

- **Simulate** on the weakest path screen plays the weakest route, or any chosen way in and room.
- The figure follows the route and times from step 11. Nothing is random.
- Doors and windows open as the figure reaches them. Camera squares turn yellow while a camera sees the figure, and a vibration phone pulses when its opening is used.
- Play, pause, restart, a time slider, four speeds, overhead, follow and free views, and **Skip to first detection**. In a browser: space, the arrow keys, Home and End.
- **Fix this route** moves one phone in a copy of the layout and plays both on the same clock. It is saved only with **Use this layout**.
- **Example home:** **See an example home** on the app's first screen, or **Example simulation** in the house plan's menu. It is made up, needs no account or internet, and saves nothing.
- With the phone set to reduce motion, the phone being moved jumps straight to its new place.

## Checked (2026-12-24)

- Unit tests: the start, the end and every opening, moving back in time, no sensors, early and late detection, cameras reacting only where they see, and no way through walls.
- Headless Chrome at phone size: playback, slider both ways, keyboard, the comparison, keeping or closing without saving, saving only on **Use this layout**, resetting the example and no page errors.
- Android 15 emulator, all 24 device tests: the example without signing in, and the simulation opened from the owner's weakest path.

## Still to check

- Smoothness on the viewer phone, above all with two views at once, and how long **Fix this route** takes there.
- The example on a phone in aeroplane mode. It loads only files built into the app, but this was not tried.
- The reduced motion setting.
- Whether a new viewer understands the before and after in under a minute.
- The Android 7.0 emulator.

## Limits

- The figure is a simple shape and walks in straight lines between 25 cm squares.
- Camera views react square by square, as in the score.
- On a phone the 3D views are small while two are compared.
