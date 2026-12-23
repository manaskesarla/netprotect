# Step 8: 3D house builder

**Goal:** let the owner draw a simple floor plan and turn it into a 3D house in about 10 minutes.

- **Needs:** [step 0](00-foundations.md)
- **Used by:** steps 9-13 and 15
- **Technology:** TypeScript, Three.js, Vite, Vitest, Android WebView

It can be built entirely in a browser. No phones, account or cloud are needed.

## What the user sees

1. They draw rooms as boxes and enter real measurements.
2. They add doors, windows and large furniture.
3. They tap "View in 3D" and explore the house.

## Tasks

### 8.1 Load and save a plan

1. Create types for the [house plan format](../shared-contracts.md#house-plan).
2. Validate a file before using it.
3. Load, save and export the same format.
4. Keep file handling separate from drawing.

**Check:** both sample houses can be loaded and saved without losing information.

### 8.2 Create the drawing area

1. Show a grid with metre labels.
2. Add pan and zoom for mouse and touch.
3. Snap points to the nearest 10 cm.
4. Show the measurement while drawing.
5. Convert screen positions to house coordinates in one shared function.

**Check:** a room drawn as 4 m × 3 m is saved with exactly those sizes at every zoom level.

### 8.3 Add rooms

1. Drag out a rectangular room.
2. Enter its name, width and length.
3. Move, resize, duplicate and delete it.
4. Snap walls together when they are close.
5. Support L-shaped rooms by letting the owner add and move corners.

**Check:** two neighbouring rooms share a wall without a gap or overlap.

### 8.4 Add doors and windows

1. Let the owner place an opening on a wall.
2. Set its width, type and opening time.
3. Work out which rooms it connects, or whether it leads outside.
4. Move it with the wall.
5. Start with doors 2.0 m high, and windows from 0.9 m to 2.1 m. Keep these as display settings.

**Check:** an opening always lies on a wall and connects two valid spaces.

### 8.5 Add large furniture

1. Add wardrobe, bed, sofa, table and custom box shapes.
2. Set position, size, height and rotation.
3. Save it as an obstacle polygon.

**Check:** a rotated item keeps its position and size after reopening.

### 8.6 Find mistakes

Check for:

- overlapping rooms
- walls that cross themselves
- openings away from a wall
- rooms with no way in
- furniture outside a room
- impossible sizes

Highlight the problem and explain how to fix it. Allow saving an unfinished draft, but don't use it for later calculations.

**Check:** each problem has a sample and an automated test.

### 8.7 Build the 3D walls

1. Collect all room edges.
2. Split overlapping edges where they meet, then remove duplicates.
3. Cut out openings, adding wall above doors and around windows.
4. Extrude the remaining pieces to the wall height.
5. Convert plan `x` and `y` to Three.js `x` and `z`. Use Three.js `y` for height.

**Check:** the two-room sample has one shared wall, not two overlapping ones.

### 8.8 Build the 3D view

1. Add floors, room names, walls and furniture.
2. Make walls between the user and a room partly transparent.
3. Add rotate, zoom, pan, reset and top-down controls.
4. Highlight a room when it is tapped.
5. Draw a new frame only when something changes, to save battery.

**Check:** the five-room house moves smoothly on the chosen viewer phone.

### 8.9 Put it in the Android app

1. Load the packaged web files using Android's local asset loader.
2. Pass plans between Kotlin and TypeScript as validated messages.
3. Block other websites from loading in this WebView.
4. Save plans on the phone first, and add household sync when step 1 is available.
5. Allow only the owner to read or change them.

**Check:** the same plan opens in the browser and Android app.

### 8.10 Make editing forgiving

1. Add undo and redo.
2. Autosave a draft.
3. Ask before replacing or deleting a house.
4. Include a short guided example.

**Check:** closing the app in the middle of drawing loses no more than the last action.

## Tests

- Unit tests for measurements, shared walls, openings and mistakes
- Save and reopen both samples
- Mouse, touch and small-screen use
- Three people drawing a simple home without help

## Not in this step

Phone scanning, stairs, several floors, realistic furniture or a photo-quality model.

## Done when

- [ ] A new user can draw a five-room home in about 10 minutes. Not tried with a person.
- [x] Every sample mistake has a clear message.
- [x] Saving and reopening gives the same house.
- [x] Walls and openings match the plan in 3D. Tested on the samples.
- [x] It works in the browser and Android app. Chrome and the Android 15 emulator.

See [the results](../results/house-builder.md).
