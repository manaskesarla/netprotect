# Fog of war (step 10)

**Status: works with pretend phones in a desktop browser and with a stand-in camera on the Android 15 emulator. No real phone has been switched off to test it.**

## How it works

- A camera counts as working only if it is online (reported in the last 3 minutes), recording and not overheated.
- A floor square is clear if a working camera covers it. Otherwise it darkens over 10 minutes from the last time one did. A square no camera has covered is striped.
- Doors count as closed, because the app can't know whether one is open. Coverage here can therefore be lower than under **Cameras** with doors open.
- What was seen is kept square by square, so moving a phone on the map changes nothing that was seen before.
- The history stays on the viewing phone (in the browser, in the browser's storage). It is not shared with another phone.
- The fog is one see-through sheet with a few pixels per square, so it costs one draw call however large the house is.
- A move is suggested only if it shows at least 5 percentage points more of the floor. Places along the walls are tried, turned in 15° steps, and squares near a way in count three times.
- **Sample replay** plays 20 minutes of made-up reports for the five-room house and says that it is a simulation.

## Checked (2026-12-23)

- Unit tests: 0, 5, 10 and 20 minutes, every online, recording and overheated combination, overlapping cameras, a moved phone, missing reports, saving and reading the history, replay and move suggestions.
- Headless Chrome at phone size: turned a camera off, reopened, tapped a square, previewed and saved a move, and ran the replay.
- Android 15 emulator: the fog changed as a stand-in camera reported that it was recording and then that it had stopped.

## Still to check

- Switch off a real camera and watch the fog change once it is marked offline.
- The five-room replay stays smooth on the viewer phone, and how long a suggestion takes there.
- "Status may be old" with the viewer in aeroplane mode, and reconnecting.
- A change saved on a second owner phone arriving while the first shows the house.
- The reduced motion setting.

## Limits

- History is recorded while the house plan is open. A camera that fell silent in between is still counted up to its last report, if the plan had seen it working at that place before.
- The fog is only as good as the [coverage estimate](coverage.md), which has not been compared with a real room.
- "Seen" means a working camera points there. It does not mean the area is safe.
