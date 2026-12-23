# Coverage map (step 9)

**Status: works on the sample houses in a desktop browser and on the Android 15 emulator. It has not been compared with a real room.**

## How it works

- The floor is cut into 25 cm squares. A square counts as seen if a camera has a clear view of a point 1 m above its centre, within its range and angles.
- Walls, closed doors, the parts of a wall around a door or window, and furniture that reaches the line of view all block it. A line through a corner counts as blocked.
- Positions are saved with the house plan, so only the owner can read them.
- The angles of view are estimated on the camera phone from its sensor size and lens, for the 16:9 video it records. They are sent with its health report after it has recorded. Without them the map starts at 65° across and 50° up and down. The owner can correct them by marking where the edge of the picture meets the floor.
- The calculation runs in a background worker, and only a camera that moved is recalculated.

## Checked (2026-12-23)

- Unit tests: the three worked examples, all four directions and across 0°, walls, corners, windows, furniture, combining cameras, placing, edge marking, and the same direction on the plan and in 3D.
- Five-room house with five cameras: about 20 ms to calculate on the development computer.
- Headless Chrome at phone size: placed, dragged, marked, added, removed, undone, reloaded and shown in 3D.
- Android 15 emulator: a paired camera was placed, the position reached the household and the covered percentage was shown.

## Still to check

- **Real room comparison:** measure a room, place a phone, mark 20 floor points (some near the edge and behind furniture), hold an object 1 m above each and compare with the camera picture. Record every mismatch here with its likely cause.
- The estimated angles against a real camera picture.
- That a change shows within one second on a real viewer phone.
- Dragging with real fingers.

## Limits

- The map is an estimate. Lens bending is ignored, and so is any extra cropping by the phone's video stabilisation.
- Open windows and doorways are treated as clear, and so is window glass.
- A phone's tilt and direction are what the owner enters. The app does not measure them.
