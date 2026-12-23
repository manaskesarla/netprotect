# Step 4: Phone health

**Goal:** protect old phones from overheating and tell the owner when one needs attention.

- **Needs:** [step 2](02-qr-pairing.md) and [step 3](03-continuous-recording.md)
- **Used by:** steps 10, 14 and 16
- **Technology:** Android battery and temperature information, Firestore, Cloud Functions

It can be built on one phone by using sample reports and a fake recorder.

## Safety first

The app can't detect every damaged battery. Setup must tell the user to:

- stop using a swollen, leaking, bent or unusually hot phone
- use an undamaged charger suitable for that phone
- keep it on a hard surface with open air around it
- keep it away from sunlight, bedding, curtains and paper

**Never deliberately overheat a phone to test this feature.** Use sample temperatures.

## Temperature actions

| Battery temperature | State | Action |
|---|---|---|
| Below 40 °C | Normal | Use normal settings |
| 40 °C or more | Warm | Warn the owner |
| 43 °C or more | Hot | Lower the frame rate, video rate and detection rate |
| 46 °C or more | Too hot | Save the current file, stop recording and send an urgent alert |

These are cautious starting points, not manufacturer limits. A phone must fall 2 °C below a limit before leaving that state. Recording can start again only below 38 °C.

## Tasks

### 4.1 Read the phone's condition

1. Read battery percentage, charging state and battery temperature. Android gives temperature in tenths of a degree, so divide by 10.
2. Read free storage and recording state.
3. Where supported, also read Android's own overheating status.
4. Treat missing or impossible values as unknown, not normal.

**Check:** displayed values match the phone's settings or a test tool.

### 4.2 Decide the health state

1. Put the temperature rules in a small function with no Android code.
2. Use the more serious result from battery temperature and Android's status.
3. Require three readings, 10 seconds apart, before moving to a cooler state. Move to a hotter state immediately.

**Check:** a sample moving between 42.9 °C and 43.1 °C doesn't keep changing the video quality.

### 4.3 Protect the phone

1. Send quality changes to the recording service.
2. At 46 °C, finish the file and stop the camera, live view and detection.
3. Explain what happened on the phone and in the notification.
4. Ask the owner before restarting after an overheating stop.

**Check:** simulated temperatures trigger the correct actions in the correct order.

### 4.4 Send health reports

1. Send the [health report](../shared-contracts.md#health-report) every minute.
2. Send one immediately when charging, recording or temperature state changes.
3. Save only the latest report on the device record.
4. Save important changes as events, not every report.

**Check:** five phones send about 7,200 normal reports in a day, and no phone sends a rapid burst.

### 4.5 Detect offline phones

1. Save the server's time as `lastSeenAt`.
2. Run a server check every minute.
3. Mark a phone offline after 3 minutes without a report.
4. Create one `offline` event, rather than one every minute.
5. Mark it online when reports return.

**Check:** turning off Wi-Fi creates one alert within about 4 minutes.

### 4.6 Build the owner's health view

Show each phone's status in plain words:

- "Recording normally"
- "Warm: video quality may drop soon"
- "Stopped: phone is too hot"
- "Offline since 14:32"
- "Storage is almost full"

Tapping it shows battery, charging, temperature, storage and what to do.

**Check:** colour is never the only sign of a problem.

### 4.7 Add low battery alerts

1. Alert at 20% when it isn't charging.
2. Alert at 5% that the phone may soon stop.
3. Don't repeat either alert until the phone has been charged above that level.

**Check:** a sample falling from 21% to 4% creates two alerts.

## Tests

- Unit tests immediately below, on and above each limit
- Sample reports for normal, overheating, low battery and missing data
- Repeated Wi-Fi loss and return
- A real 1-hour recording under normal room conditions

## Problems to expect

| Problem | Response |
|---|---|
| Some phones report poor temperature data | Also use Android's status and show "Unknown" |
| The whole home loses Wi-Fi | Combine the offline alerts into one |
| Constant charging wears the battery | Show advice now. Smart plug control is a later idea |

## Not in this step

Smart plugs, long-term battery graphs and sensor fog.

## Done when

- [x] Every temperature limit has an automated test.
- [x] Overheating safely ends the recording. Checked with made-up temperatures on a virtual phone.
- [x] Quality doesn't flicker near a limit.
- [x] The owner receives one clear offline alert. In the app only; push notifications come with step 6.
- [x] The safety check appears before a phone is first used.

Still to do on real phones: compare the shown values with the phone's own settings, turn Wi-Fi off and time the alert, and the 1-hour recording.
