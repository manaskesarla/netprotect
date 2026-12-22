# Core steps

Steps 0-7 create a working camera system. Data formats are in [shared contracts](shared-contracts.md).

## Step 0: Foundations

**Goal:** settle the basic choices and create an app that opens.

**Suggested tools, to confirm in this step**

| Part | Suggestion |
|---|---|
| Android app | Kotlin with Jetpack Compose |
| Camera | CameraX |
| Accounts, data, notifications and clips | Firebase |
| Live video | WebRTC with a relay server |
| Person detection | A small on-device model run with LiteRT or MediaPipe |
| 3D house | Three.js, so it can also run on a computer |

**Build**

1. List the old phones available, with their Android version, storage, and camera and battery condition.
2. Choose the oldest supported Android version from that list and the current limits of the chosen libraries.
3. **Prove the riskiest part:** on the weakest phone, record, stream and run detection from the camera at the same time. If it can't cope, decide which quality to lower first.
4. Create the Android project, a cloud test project and automatic build checks.
5. Finalise the shared contracts and create the sample data.
6. Set a cloud spending alert.

**Done when**

- [ ] The app opens on the oldest chosen phone.
- [ ] The camera test results and tool choices are written down.
- [ ] Sample data loads in an automated test.
- [ ] No secret keys are in the repo.

## Step 1: Household account

**Goal:** the owner can create a household and sign in to it.

**Build**

1. Add sign up, sign in, sign out and password reset.
2. Create a household on first sign-in and make that person the owner.
3. Add an empty "My cameras" home screen.
4. Add server rules that block access to other households.
5. Let the owner delete the household and all its data.

**Test alone:** create two test households and try to read one from the other.

**Done when**

- [ ] The owner stays signed in after restarting the app.
- [ ] The cross-household test is refused by the server.
- [ ] Deleting a household removes its data.

## Step 2: QR pairing

**Goal:** add an old phone in under a minute, without typing a password on it.

**Build**

1. The owner taps "Add phone", which shows a QR code containing a one-time code that expires after 5 minutes.
2. The old phone scans it, gets its own device identity and joins the household.
3. If its camera is broken, let the user type a short one-time code instead.
4. Ask for a phone name and role.
5. Enforce the 5-phone limit on the server. Viewer phones do not count.
6. Show each phone as online or offline, and let the owner rename or remove it.

**Test alone:** pair two phones with a test household.

**Done when**

- [ ] A phone joins using the QR code, and another using the typed code.
- [ ] Used and expired codes are refused.
- [ ] A removed phone immediately loses access.
- [ ] A sixth camera or sensor phone is refused.

## Step 3: Continuous recording

**Goal:** a phone records like CCTV from Start until Stop.

**Build**

1. Add Start and Stop, with a clear recording indicator on screen.
2. Record using an Android foreground service, which shows a permanent notification.
3. Save video in short segments, so a crash loses only the last few seconds.
4. Keep a storage reserve and delete the oldest segments first.
5. Continue recording when Wi-Fi or charging stops.
6. Restart recording after an app crash where Android allows it. Newer versions limit starting the camera from the background, so after a reboot show a "Tap to resume" notification and tell the owner.
7. Guide the user through battery settings that may stop the app.

**Test alone:** use one phone, with no account or cloud.

**Done when**

- [ ] A phone records for 24 hours with the screen off.
- [ ] Turning off Wi-Fi and unplugging the charger do not stop recording.
- [ ] A forced crash loses no more than one segment.
- [ ] Full storage removes old footage instead of stopping recording.

## Step 4: Phone health

**Goal:** keep old phones safe and tell the owner when one has a problem.

**Build**

1. Read battery level, charging state, battery temperature and free storage.
2. Send a health report every minute, and immediately after an important change.
3. Lower the load as the phone heats up. These are starting values to tune during testing:

   | Battery temperature | Action |
   |---|---|
   | 40 °C | Warn the owner |
   | 43 °C | Lower quality and frame rate |
   | 46 °C | Stop recording and alert the owner |
   | Back below 38 °C | Allow recording again |

4. Mark a phone offline after three missed reports.
5. Add a setup safety check: no swollen or damaged battery, a suitable charger, open airflow and no direct sunlight.

**Test alone:** feed in sample health reports. Do not deliberately overheat a phone.

**Done when**

- [ ] Each temperature level triggers the right action.
- [ ] Quality does not flicker up and down near a limit.
- [ ] The owner is told when a phone goes offline.

## Step 5: Live view

**Goal:** see every camera from anywhere.

**Build**

1. Stream one camera to one viewer on the same Wi-Fi.
2. Add a relay so it works on mobile data and other networks.
3. Add the grid for up to 5 cameras, using low-quality streams.
4. Open one camera in higher quality when it is tapped.
5. Stream only while someone is watching.
6. Show clear offline, reconnecting and overheated states.

**Test alone:** use two phones, with one on mobile data.

**Done when**

- [ ] Live video opens within 5 seconds on a normal connection.
- [ ] The delay is normally under 2 seconds.
- [ ] Recording continues while someone watches.
- [ ] A person outside the household cannot open a stream.

## Step 6: Person detection and alerts

**Goal:** alert the owner about people, not every movement.

**Build**

1. Run a cheap motion check on small frames.
2. Run person detection only after motion.
3. Require a person in several checks before creating an event.
4. Group nearby detections into one event.
5. Send a notification that opens the event.
6. Add a cooldown and a sensitivity setting.

**Test alone:** run the sample videos through detection.

**Done when**

- [ ] The video with a person creates one event, and the empty one creates none.
- [ ] Results are measured on at least 20 staged clips, including dim light and pets.
- [ ] Missed people and false alerts are written down.
- [ ] A person normally triggers a notification within 10 seconds.

## Step 7: Cloud clips and playback

**Goal:** watch person clips from any signed-in phone, even if the camera is offline.

**Build**

1. Cut a clip from 5 seconds before the person appears to 5 seconds after they leave. Split long events into parts.
2. Upload clips using a queue that survives restarts and lost Wi-Fi.
3. Add a timeline with camera and date filters.
4. Play cloud clips, and let the owner delete them.
5. Play older full recordings from the camera phone while it is online.
6. Delete cloud clips automatically after 7 days.

**Test alone:** use a test clip and a sample event.

**Done when**

- [ ] A clip plays after the camera phone is switched off.
- [ ] A clip created offline uploads once Wi-Fi returns, without duplicates.
- [ ] Expired clips are removed from both storage and the timeline.
- [ ] Other households cannot open the clip.
