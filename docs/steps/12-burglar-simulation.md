# Step 12: Burglar simulation

**Goal:** turn the weakest path into a clear 3D simulation, then show how moving one phone improves it.

- **Needs:** [step 11](11-weakest-path.md)
- **Used by:** step 16
- **Technology:** TypeScript, Three.js, Vitest

It uses a saved route and sample house. No phones, cloud or ML are needed.

## What the user sees

1. They choose "Weakest route", or pick an entry and a room.
2. A simple figure enters the 3D house.
3. Camera views and sensors react as the figure moves.
4. A result explains where the home is weak.
5. "Fix this route" compares the current layout with a better one.

## Tasks

### 12.1 Create the timeline

1. Read the route, times and openings from step 11.
2. Turn them into walking, opening and finish actions.
3. For any time in the simulation, calculate one exact position and action.
4. Keep this logic separate from the 3D drawing.

**Check:** the timeline ends at the same second as the route in step 11.

### 12.2 Animate the figure

1. Use a simple, non-realistic figure.
2. Move it along the route and turn it smoothly.
3. Pause at doors and windows while they open.
4. Leave a trail behind it.

**Check:** the figure never passes through a wall or misses an opening.

### 12.3 Show sensors reacting

1. Draw each camera's view.
2. Highlight a camera when the figure enters its covered area.
3. Pulse a vibration sensor when its opening is used.
4. Label the first moment as "Could be seen here".
5. Keep adding to the estimated chance of detection using step 11's formula.
6. When it passes 50%, label it "More likely than not detected".

Don't use random results. The same layout must always give the same simulation.

**Check:** a camera reacts only in squares it covers.

### 12.4 Add playback controls

1. Add play, pause, restart and a time slider.
2. Add 0.5×, 1×, 2× and 4× speeds.
3. Add overhead, follow and free camera views.
4. Add "Skip to first detection".
5. Support keyboard controls in the browser.

**Check:** moving the slider backwards restores the correct figure, doors and sensor states.

### 12.5 Show live figures

Beside the house, show:

- elapsed time
- time out of view
- chance of detection so far
- current room
- next sensor or opening

**Check:** final values match step 11.

### 12.6 Explain the ending

Create a short result from the route:

> "The figure reached Bedroom in 16 seconds. No sensor covered the route. The biggest gap is the front door."

Add the estimate warning from step 11.

**Check:** wording is correct for no sensors, late detection and early detection.

### 12.7 Fix the route

1. Copy the current layout.
2. Apply step 11's suggested phone move to the copy.
3. Calculate the weakest route again. It may now use a different entry.
4. Animate the phone moving to its new place.
5. Play the new weakest route.
6. Save the layout only when the owner chooses "Use this layout".
7. Remind them to move the real phone and check its live view.

**Check:** closing or cancelling leaves the original layout unchanged.

### 12.8 Compare before and after

| Measure | Before | After |
|---|---|---|
| Weakest path score | From step 11 | From step 11 |
| Time out of view | From route | From route |
| Home coverage | From step 9 | From step 9 |

Play both on the same clock. Show them side by side on a computer and one above the other on a phone.

**Check:** both views stay in time when paused, moved or changed in speed.

### 12.9 Add a demo mode

1. Include a fictional home with a clear weakness and a useful fix.
2. Label it "Example home".
3. Make it work without signing in or going online.
4. Add a reset button.

**Check:** a new viewer understands the before and after result in under one minute.

## Privacy and tone

- Only the owner can run it on their real home.
- Don't add a public sharing link for real homes.
- Focus on fixing gaps. Don't include instructions for breaking locks or avoiding alarms.
- Use only the fictional home in public screenshots.

## Tests

- Unit tests at the start, end and every opening
- Slider movement in both directions
- No route, no sensors and a new weakest route after the fix
- Reduced motion, small screens and keyboard use
- A smoothness test on the viewer phone

## Not in this step

Random intruders, weapons, violence, police response or multiple people.

## Done when

- [x] The simulation exactly follows the route and times from step 11.
- [x] Sensors react only where they should.
- [x] The before and after comparison works.
- [x] A fix never changes the saved layout without approval.
- [x] The example home works offline.
