# Standout steps

Steps 8-16 make NetProtect different. Data formats are in [shared contracts](shared-contracts.md).

Steps 8-12 need no phones or cloud. They can be built using the sample houses.

## Step 8: 3D house builder

**Goal:** the owner creates a simple 3D model of their home in about 10 minutes.

**Build**

1. Add a floor plan editor for drawing box-shaped rooms and entering their sizes.
2. Add doors, windows and large furniture.
3. Check for mistakes, such as overlapping rooms or a door that isn't on a wall.
4. Turn the plan into a 3D model with see-through walls.
5. Add rotate, zoom and top-down controls.
6. Save the plan in the shared format.

**Test alone:** open both sample houses and draw a new one.

**Done when**

- [ ] A five-room home can be drawn without help.
- [ ] Saving and reopening gives the same house.
- [ ] Invalid plans show a clear message.
- [ ] The model moves smoothly on the viewer phone.

## Step 9: Coverage map

**Goal:** show what each camera can and can't see.

**Build**

1. Let the owner drag phones onto the plan and set their height and direction.
2. Divide the floor into 25 cm squares.
3. For each square, check whether it is in the camera's range and field of view.
4. Trace a line from the camera to a point 1 m above the square. Walls and tall furniture block it. Treat doors as closed by default, with an option to view them open.
5. Combine all cameras, recording which phones see each square.
6. Show the percentage covered for each room and for the home.

**Test alone:** use the good and poor sample placements.

**Done when**

- [ ] Cameras never see through walls.
- [ ] Moving or turning a phone updates the map within a second.
- [ ] A real room test, walking to marked points, broadly matches the map. Differences are written down.

## Step 10: Fog of war

**Goal:** make blind spots obvious, including new ones caused by a phone failure.

**Build**

1. Show each square in one of three states:

   | State | Look |
   |---|---|
   | Seen by a working camera | Clear |
   | Was covered, but its camera stopped | Gets darker over 10 minutes |
   | Not covered by any camera | Dark |

2. Update the fog when a phone goes offline, overheats or stops recording.
3. Show when an area was last seen, such as "Hall: 6 minutes ago".
4. Suggest which working phone could cover the most important gap.
5. Use patterns and labels as well as colour.

**Test alone:** replay sample health reports against a sample house.

**Done when**

- [ ] Turning a sample camera off starts the fog, and turning it on clears it.
- [ ] Areas covered by another camera stay clear.
- [ ] The suggestion improves coverage when applied.

## Step 11: Weakest path score

**Goal:** find the route an intruder could take with the lowest chance of being noticed.

**Build**

1. The owner marks entry points, such as doors and windows, and rooms to protect.
2. Connect floor squares into a map of possible movement. Rooms connect only through openings.
3. Give each square and opening a chance of detection and a time to cross:
   - no working sensor: 0% chance
   - seen by a camera: a chance per second that falls with distance
   - vibration sensor on an opening: a chance for each opening attempt
4. Turn each chance `p` into a cost of `-ln(1 - p)`. Cap `p` at 0.99, and add a tiny cost for time so that ties favour quicker routes.
5. Use Dijkstra's algorithm to find the lowest-cost route from any entry to each protected room.
6. Combine the chances along the route. The path score is the estimated chance of detection, from 0 to 100.
7. Explain it plainly: "Back door to bedroom: about 14 seconds, 0% chance of detection."
8. Suggest one phone move, then show the score before and after.

Starting values are a walking speed of 1.4 m/s and the opening times in the house plan. **The score compares layouts. It is an estimate, not a safety guarantee**, and the app must say so.

**Test alone:** use small houses where the weakest route can be worked out by hand.

**Done when**

- [ ] Results match the hand-worked examples.
- [ ] Routes never pass through walls or furniture.
- [ ] Adding a sensor never lowers the score.
- [ ] A five-room home is scored within 2 seconds.

## Step 12: Burglar simulation

**Goal:** show the weakest path as a 3D simulation anyone can understand.

**Build**

1. Animate a virtual intruder along the route from step 11.
2. Show camera views, and make them react when the intruder is seen.
3. Add play, pause, speed and restart controls.
4. Show a running clock, time unseen and the first place of detection.
5. Add "Fix this route", which applies the suggested phone move to a copy of the layout and runs it again.
6. Compare before and after side by side.
7. Let the owner choose an entry and a target room.

**Test alone:** use a saved route and a sample house.

**Done when**

- [ ] The simulation matches the route and times from step 11.
- [ ] Detection happens only where the coverage map allows it.
- [ ] The fix does not change the real layout until the owner confirms.
- [ ] Only the owner can open it.

## Step 13: Vibration sensor

**Goal:** give phones with broken cameras a useful job on doors and windows.

**Build**

1. Add a vibration mode that reads the motion sensor in a foreground service.
2. Show how to attach the phone firmly without blocking the door or its airflow.
3. Learn the normal background movement for 60 seconds.
4. Remove gravity and slow drift, then measure the strength, length and pattern of each vibration.
5. Start with simple rules for `knock`, `opened` and `forced_entry`. Consider ML only if real recordings show that the rules aren't good enough.
6. Add a guided test: knock, open and close the door, then adjust sensitivity.
7. Send events and alerts, and link the sensor to its opening on the house plan.

**Test alone:** replay the recorded vibrations, then try one phone on a door.

**Done when**

- [ ] At least 9 of 10 test knocks and openings are detected.
- [ ] A normal hour creates no more than one false alert.
- [ ] It works on a phone with no usable camera.
- [ ] Results are recorded for at least two kinds of door or window.

## Step 14: Black box

**Goal:** keep the last 30 seconds if a phone is grabbed, unplugged or destroyed.

A phone that is suddenly switched off can't send anything. Each camera therefore **copies its recent video to another phone all the time**, before anything goes wrong.

**Build**

1. While recording, send short encrypted video segments to another household phone over Wi-Fi.
2. The receiving phone keeps only the latest 30 seconds from each camera.
3. Trigger the black box when:
   - the phone is lifted or moved sharply
   - its camera is suddenly covered
   - its battery is nearly empty
   - it disappears without a normal Stop
4. On a trigger, the receiving phone locks those 30 seconds so they aren't overwritten. The camera phone sends whatever else it can.
5. Upload the saved clip and alert the owner.
6. Choose another receiving phone if the first goes offline.
7. Add an "I'm moving this phone" button to prevent false alarms.

**Limits:** if the Wi-Fi router loses power, phones can't use it to copy video. They keep recording locally and send clips later. If a camera is destroyed during that time, its newest footage may be lost. Direct phone-to-phone links are a possible later improvement.

**Test alone:** use two phones and a local test clip, without the cloud.

**Done when**

- [ ] After the camera app is force-stopped, the other phone has the last 30 seconds, missing no more than the final 3.
- [ ] Picking up the phone triggers an alert.
- [ ] A normal Stop does not trigger one.
- [ ] Saved clips can't be read by someone holding the receiving phone unless they are signed in with access.

## Step 15: Living 3D house

**Goal:** show people as moving figures in the 3D house.

**Build**

1. Calibrate each camera: the owner taps four floor points in the picture and the same points on the plan.
2. Use the bottom of the detected person as their feet, and convert it to a floor position.
3. If their feet are hidden, show only which room they are in.
4. Smooth the movement and give each person a temporary ID.
5. Merge detections when two cameras see someone in nearly the same place at the same time.
6. Show a simple figure in the 3D house, with uncertain positions faded.
7. Save positions so an event can be replayed from any angle.
8. Let the owner tap a figure to open the matching live camera.

This step does not use face recognition or try to say who someone is.

**Test alone:** replay the sample positions in a sample house.

**Done when**

- [ ] At marked test points, the figure is normally within 1 m of the real position.
- [ ] One person seen by two cameras normally appears once.
- [ ] Movement appears within 2 seconds.
- [ ] Figures disappear when they are no longer detected.

## Step 16: Complete demo

**Goal:** prove that everything works together and present it clearly.

**Build**

1. Set up at least three old phones: two cameras and one vibration sensor.
2. Run them for 72 hours. Record failures, temperatures, false alerts and data use.
3. Add a small impact screen showing phones reused and the estimated cost of buying cameras instead. Show where each estimate comes from.
4. Fix the most serious problems.
5. Record this demo:
   1. Open the 3D house and show the fog.
   2. Run the burglar simulation and find the weakest path.
   3. Move a phone and show the better score.
   4. Trigger the vibration sensor on the door.
   5. Watch a person move through the living 3D house.
   6. Grab a camera and show the black box clip.
6. Update the main README with screenshots, results and known limits.

**Done when**

- [ ] The full demo works three times in a row.
- [ ] The 72-hour results are published honestly, including failures.
- [ ] A new person can set up the project using the README.
