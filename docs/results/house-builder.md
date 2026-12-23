# 3D house builder (step 8)

**Status: works in a desktop browser and on the Android 15 emulator. No person has tried to draw a home with it yet.**

## How it works

- The page in [`house`](../../house) is the whole editor and 3D view. It is packaged in the app and can load nothing from outside it.
- Every finished action is saved. In the app the plan goes to private storage on the phone, then to `households/{householdId}/private/house`, which only the owner can read. The copy changed last wins.
- A plan with mistakes is kept as a draft. Later steps must use it only when `ready` is true.
- Furniture kind is kept in the obstacle's ID (`bed_1`), so the plan format is unchanged.

## Checked (2026-12-23)

- Unit tests: both samples survive saving, each kind of mistake, exact sizes at any zoom, shared walls, openings, furniture, walls and fading.
- Headless Chrome at phone size: drew two rooms, doors, a window and furniture by touch, then undo, reload, 3D, and mouse drawing.
- Android 15 emulator: the example saved on the phone, reached the household, opened in 3D and came back on a phone without a copy.

## Still to check

- Three people draw a simple home without help, and one draws five rooms in about 10 minutes.
- The five-room house moves smoothly on the viewer phone.
- Pinch zoom with real fingers, and typing into the panel with the keyboard open.
- "Open a file" inside the app. "Save a file" opens the phone's file screen, but the written file hasn't been checked.

## Limits

- One floor. Rooms are outlines with straight walls; an L-shape is made by dragging the dot in the middle of a wall.
- A phone with a WebView older than version 83 (the Android 7.0 emulator, for one) is told to update it.
- Editing on two phones at once is not merged: the later save replaces the earlier one.
