# Step 16: Complete demo

**Goal:** prove the whole system works on real old phones, measure it honestly and present it as a portfolio project.

- **Needs:** all earlier steps
- **Technology:** the complete project

## Equipment

- Two old phones as cameras
- One old phone as a vibration sensor, ideally with a broken camera
- One viewer phone
- Safe chargers and secure mounts
- Written permission from everyone who may be recorded

## Tasks

### 16.1 Prepare a clean setup

1. Create a new test household.
2. Install the same app build on every phone.
3. Pair, name and place each phone.
4. Draw the demo home and calibrate both cameras.
5. Check that the recording indicators are visible.

**Check:** someone who didn't build the app can follow the setup instructions.

### 16.2 Test complete journeys

| Journey | Expected result |
|---|---|
| Person enters the hall | Alert, cloud clip and 3D figure |
| Someone knocks on the door | Vibration event at the correct opening |
| A camera loses power | It continues on battery |
| Wi-Fi stops and returns | Local recording continues and events upload later |
| A camera is grabbed | Black box clip and tamper alert |
| A camera goes offline | Its area becomes foggy |
| The suggested phone move is used | Coverage and weakest path update |
| A phone is removed from the household | It loses access immediately |

**Check:** save the result of every journey, not only the successful ones.

### 16.3 Run for 72 hours

1. Record the starting battery, storage and app version.
2. Run all three phones continuously. Check them in person during the first few hours.
3. Collect temperature, recording gaps, disconnections, false alerts, missed test visits, upload size and cloud cost.
4. Stop a phone immediately if it becomes swollen, too hot or damaged.
5. Don't silently restart a failed test. Record what happened first.

**Check:** `docs/results/72-hour-test.md` contains a daily table and all failures.

### 16.4 Fix the important problems

Fix them in this order:

1. Safety or privacy
2. Lost recordings
3. Security access
4. Missed or false alerts
5. Confusing screens
6. Visual polish

Repeat any test affected by a fix. If recording changes, repeat the full 72 hours.

**Check:** no known safety, privacy or access problem remains.

### 16.5 Review security and privacy

1. Repeat every access test with signed-out, removed and wrong-household users.
2. Search the repo for keys, real addresses, home plans and footage.
3. Check that logs contain no pictures, passwords or keys.
4. Delete a complete test household and confirm that its data is gone.
5. Update old or unsafe packages.

**Check:** write the results and any known limits in `docs/results/security-review.md`.

### 16.6 Add the impact screen

1. Show the number of phones reused.
2. Show their total weight, if weighed. Call it "devices kept in use", not guaranteed waste prevented.
3. Compare the cost with buying the same number of basic cameras.
4. Include mounts, chargers, cloud services and electricity.
5. Link each estimate to its source and date.

**Check:** every number can be recalculated from the information shown.

### 16.7 Prepare the demo

Aim for three minutes:

| Time | Show |
|---|---|
| 0:00 | The old phones and the problem |
| 0:20 | The 3D house and fog |
| 0:45 | The burglar simulation finding the weakest path |
| 1:15 | One phone move and the improved score |
| 1:35 | A knock on the door |
| 1:50 | A person moving through the living 3D house |
| 2:15 | A camera being grabbed and its black box clip |
| 2:40 | Test results, impact and limits |

Prepare the fictional home as an offline backup. Say so if it is used.

**Check:** complete the live demo three times in a row.

### 16.8 Finish the portfolio page

Update the main README with:

- a short description and demo video
- screenshots of the fictional home only
- a simple system diagram
- setup instructions
- your measured results
- what you built and which libraries you used
- known limits and next steps

Describe similar products fairly. Don't claim that a feature is the first of its kind unless you can prove it.

**Check:** a new person can run the 3D demo from the instructions without help.

### 16.9 Mark the release

1. Run all automatic checks.
2. Tag the tested version as `v1.0.0`.
3. Write release notes with features and known problems.
4. Turn off demo cloud services that are no longer needed.

**Check:** the tagged version is the same one used for the final tests.

## Limits to state clearly

- NetProtect is a portfolio project, not a certified alarm.
- It doesn't replace emergency services, smoke alarms or safe locks.
- Detection, coverage and path scores can be wrong.
- Old phones may no longer receive security updates. Use a separate guest network where possible, but check that phones can still reach each other for the black box.

## Done when

- [ ] Every main journey has a recorded result.
- [ ] The 72-hour test and its failures are published.
- [ ] Security and deletion checks pass.
- [ ] The live demo works three times in a row.
- [ ] A new person can follow the README.
- [ ] Version `v1.0.0` is tagged.
