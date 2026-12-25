# Living 3D house: results

**Real accuracy has not been measured.** No old phones were connected, so nobody has stood on marked points (task 15.10). Treat every position as an estimate until that is done.

## How it works

- The camera phone sends only the boxes around people, twice a second, while the owner has the 3D house open. It can't read the house plan.
- The owner's phone turns each box into a place on the floor, using four points marked during calibration.
- For a saved event, the camera stores the boxes (not positions) for at most 7 days. Only the owner can read them.

## What was tested

| Test | Result |
|---|---|
| Geometry, calibration, tracking and two-camera merging with made-up points | Passed (part of 129 web tests) |
| Calibration screen and sample replay in a desktop browser, with a made-up picture | Passed (11 checks) |
| Positions, still picture and saved track from camera to owner, on one Android emulator with a pretend person finder | Passed |
| Live view, older footage and house screens after the changes (emulator) | Passed |
| Access rules for saved tracks (only the camera writes, only the owner reads) | Passed |

## Not tested

- Any real camera, real person or second phone.
- Error in metres: near, far, side and partly hidden positions, with one or two cameras.
- Delay from movement to figure.
- On a phone: tapping **Calibrate picture**, watching live figures, tapping a figure and pressing **3D replay** on the timeline.

## Known limits

- A person whose feet are hidden by furniture, but not by the bottom of the picture, can be placed too far from the camera.
- Wide-angle lens bending is not corrected.
- A moved phone is noticed only if its black box reports the movement, and only while that report is among the newest 20 events. Recalibrate after moving a phone.
- A replay shows what one camera saw.
- A positions viewer counts towards the limit of two viewers per camera.
- People appear only while the camera phone is recording and person detection is running.
