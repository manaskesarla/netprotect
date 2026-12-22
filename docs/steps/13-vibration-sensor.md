# Step 13: Vibration sensor

**Goal:** give a phone with a broken camera a useful job detecting activity at a door or window.

- **Needs:** [step 2](02-qr-pairing.md), [step 6](06-person-detection.md) for alerts, and [step 8](08-house-builder.md) for its house position
- **Used by:** steps 11, 12 and 16
- **Technology:** Kotlin, Android motion sensors, foreground service, Room

Detection can be built using sample recordings before it is connected to alerts or the house.

## What it detects

| Event | Expected movement |
|---|---|
| `knock` | One or more short, separate impacts |
| `opened` | A longer movement, or a clear turn of the phone |
| `forced_entry` | A very strong impact, or several strong impacts close together |

These names describe patterns. The app can't know for certain that someone is breaking in, so the alert should say "Strong impact on Front door".

## Tasks

### 13.1 Choose the sensors

1. Require an accelerometer, which measures movement and vibration.
2. Use a gyroscope as well when the phone has one. A door turning on its hinges may barely change the accelerometer, so the gyroscope makes opening easier to detect.
3. Ask for about 100 readings a second.
4. Record the real rate, because phones may provide fewer.

**Check:** a debug screen shows a live graph on each sensor phone.

### 13.2 Keep it running

1. Use a foreground service with a visible notification.
2. Choose the correct Android service type for the target version.
3. Test whether the phone's sensors stop when the screen is off. Use a wake lock if needed.
4. Continue without Wi-Fi and save events on the phone.

**Check:** readings continue for 24 hours with the screen off.

### 13.3 Guide the mounting

1. Prefer the door or window itself if the phone is light, secure and won't be crushed.
2. Otherwise, use the frame. Explain that it detects knocks well but may miss gentle opening.
3. Use a removable mount that can hold the phone's weight.
4. Keep the phone away from hinges, wet areas, sunlight and escape routes.
5. Make sure the charging cable can't pull or trip someone.

**Check:** the phone doesn't fall or block the opening after 50 gentle uses.

### 13.4 Learn normal movement

1. Ask the owner to leave the area still for 60 seconds.
2. Save the typical movement and how much it varies.
3. Restart calibration if a strong movement happens during it.
4. Slowly adjust to background changes, but not during an event.

**Check:** calibration rejects a recording that contains a knock.

### 13.5 Clean the readings

1. Remove gravity and slow drift with a high-pass filter.
2. Combine the three directions into one movement strength.
3. Use the time saved with each reading, because the rate can change.
4. Keep a 2-second rolling window.

**Check:** a still phone gives almost the same result in any position.

### 13.6 Measure each possible event

When movement rises clearly above normal, calculate:

- strongest movement
- total length
- number and spacing of impacts
- average movement strength
- amount the phone turned, if supported

**Check:** the same sample always gives the same values.

### 13.7 Apply simple rules

1. Recognise short separate peaks as a knock.
2. Recognise longer movement or turning as opening.
3. Recognise very strong or repeated impacts as possible forced entry.
4. If several rules match, use the most serious.
5. Wait 3 seconds before creating another event of the same type.

Use ML only if recorded tests show that these rules aren't good enough.

**Check:** each labelled sample creates the expected event.

### 13.8 Add guided setup

1. Ask for three knocks.
2. Ask the user to open and close the door three times.
3. Ask for one firm push that won't damage it.
4. Show what was detected and suggest a sensitivity.
5. Let the owner test again.

**Check:** a new user can finish setup in under 5 minutes.

### 13.9 Connect events and the house

1. Save events using the [event format](../shared-contracts.md#event).
2. Send them through step 6's alert system.
3. Link the phone to its opening using `openingId`.
4. Pulse that opening in the 3D house.
5. Use the measured detection rate in step 11.

**Check:** a real knock appears on the correct door within 5 seconds when online.

## Test plan

For at least two kinds of door or window, record:

- 20 knocks
- 20 openings
- 10 firm but safe pushes
- one hour of normal life, including nearby doors and music

Never damage a door or hit glass. Save counts of correct, missed and false detections in `docs/results/vibration.md`.

## Problems to expect

| Problem | Response |
|---|---|
| Traffic or music shakes the door | Recalibrate or lower sensitivity |
| The mount becomes loose | Alert when the resting position changes and stays changed |
| The phone has poor sensors | Show that it isn't suitable during setup |

## Not in this step

Sound detection, sonar or claiming that an impact is definitely a burglary.

## Done when

- [ ] At least 18 of 20 knocks and 18 of 20 openings are detected in the chosen mounting position.
- [ ] A normal hour creates no more than one false alert.
- [ ] It works without a camera.
- [ ] It runs for 24 hours with the screen off.
- [ ] Results for two openings are recorded.
