# Step 9: Coverage map

**Goal:** calculate and show which parts of the house each camera can see.

- **Needs:** [step 8](08-house-builder.md)
- **Used by:** steps 10, 11, 12 and 15
- **Technology:** TypeScript, Three.js, Vitest

It uses sample houses and [device placements](../shared-contracts.md#device-placement). No real camera is needed.

## The main idea

The floor is divided into 25 cm squares. For each square, the app asks: could this camera see a point 1 m above it?

A camera can see it only if all of these are true:

1. It is within range.
2. It is inside the left-to-right field of view.
3. It is inside the up-and-down field of view.
4. No wall, closed door or tall furniture is in the way.

## Tasks

### 9.1 Place cameras

1. Drag a phone onto the floor plan.
2. Set its height, direction and tilt using handles or numbers.
3. Show its field of view.
4. Prevent it from being placed inside a wall or outside the house.

**Check:** the direction shown in 2D and 3D is the same.

### 9.2 Set the field of view

1. On Android, estimate it from the camera's sensor size and focal length.
2. Account for the cropped area used by video.
3. If the information is missing, start with 65° across and 50° up and down.
4. Let the owner correct it: stand where the edge of the camera view meets the floor and mark that place.

**Check:** the edges on the map broadly match a real camera picture.

### 9.3 Create the floor squares

1. Make 25 cm squares around the house.
2. Keep squares whose centres are inside a room.
3. Mark squares blocked by furniture.
4. Save each square's room and centre point.

**Check:** the total area is close to the known area of both sample houses.

### 9.4 Check distance and direction

1. Measure the flat distance from camera to square.
2. Compare the direction with the camera's yaw. Handle the jump between 359° and 0°.
3. Calculate the vertical angle to a point 1 m high and compare it with the camera's pitch.

**Check:** test cameras facing all four directions and across the 0° line.

### 9.5 Check for blocked views

1. Draw a line from the camera to the test point.
2. Find where it crosses walls, openings and furniture.
3. Treat closed doors as walls.
4. For open doors and windows, check that the line passes within the opening's width and height.
5. For furniture, compare its height with the line's height at that point.

**Check:** a camera can't see through a wall, but can see through an open door.

### 9.6 Combine cameras

For every square, save:

- the cameras that can see it
- its distance from each one
- whether it is seen by none, one or several

Show the covered percentage for each room and the whole home. Leave out squares blocked by furniture.

**Check:** adding a second camera never lowers coverage.

### 9.7 Draw the map

1. Add layers for all cameras or one selected camera.
2. Use patterns and labels as well as colour.
3. Add an "Open doors" or "Closed doors" switch.
4. Show why a tapped square isn't visible: too far, outside the view or blocked.

**Check:** the reason shown matches the calculation.

### 9.8 Keep it fast

1. Recalculate only the phone that moved.
2. Run long calculations outside the main screen thread, using a Web Worker.
3. Cancel old calculations when the owner keeps dragging.

**Check:** a change in the five-room sample updates within one second on the viewer phone.

### 9.9 Compare with a real room

1. Measure one real room and place a phone.
2. Mark 20 floor points, including points near the edge and behind furniture.
3. Hold an object 1 m above each point and check the camera picture.
4. Compare the results with the map.

**Check:** record every mismatch in `docs/results/coverage.md`, with its likely cause.

## Worked example

Use the two-room sample with the camera in the shared contracts:

- The point above `[2.2, 1.6]` is about 2.44 m away and in the middle of the view. It is visible.
- The point above `[6.0, 1.5]` is in the bedroom. It is hidden when the bedroom door is closed.
- When that door is open, the line passes through it, so the point is visible.

Make these automated tests.

## Problems to expect

| Problem | Response |
|---|---|
| A camera is mounted beside a wall | Move the calculation's starting point very slightly into the room |
| A line passes exactly through a corner | Treat it as blocked, so coverage isn't overstated |
| Wide cameras bend the picture | Explain that the map is an estimate |

## Not in this step

Live camera status, burglar routes or automatic phone placement.

## Done when

- [x] All worked examples pass.
- [x] Cameras never see through walls.
- [ ] Moving a phone updates the map within one second.
- [x] A tapped square explains why it is hidden.
- [ ] A real room comparison is recorded.

See [the results](../results/coverage.md).
