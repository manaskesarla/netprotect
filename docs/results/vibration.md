# Step 13: vibration sensor

Built without a real phone. **Nothing here has been tried on a door or window**, so there are no counts of correct, missed or false detections yet.

## What was built

A phone paired as a vibration sensor listens in a foreground service (type `specialUse`) with a wake lock, reading the accelerometer, and the gyroscope if it has one, about 100 times a second. It calibrates for a minute, shows a live graph, offers guided setup, and writes `knock`, `opened`, `forced_entry` and `tamper` events. Events made without internet are sent later. After a restart of the phone it starts listening again by itself.

The owner sees "Listening", gets an alert naming the phone, fixes the phone to a door or window on the camera map, and sees that opening pulse in 3D. The weakest path counts the sensor, and in "current status" only while it listens.

## Rules used

All are first guesses, tested only on the made-up recordings in `sample-data/vibrations`.

| Setting | Value |
|---|---|
| Gravity and drift filter | high-pass, time constant 0.16 s |
| Smallest movement counted | 0.6 (low), 0.35 (normal), 0.2 (high) m/s², or more on a shaky door |
| Strong impact | one of 10 m/s², or three of 6 m/s² |
| Opened | turned 15° or more, or moved without a break for 0.5 s |
| Knock | any shorter impact |
| Same kind again | after 3 s |
| Slipped mount | tilted 25° or more for a minute |
| Alerts | one per phone in 2 minutes, unless something more serious happens |

## Tested

- Each sample recording gives its event, also with the phone held in other directions and at half the rate.
- On an Android 15 emulator with a made-up sensor: pairing, calibration, guided setup telling nobody, a knock reaching the server and alerting, and a strong impact with the screen off.
- The emulator's own accelerometer delivers readings.
- Access rules: only a vibration phone can write movement events, in its own name.

## Still to do on real phones

- The test plan in [step 13](../steps/13-vibration-sensor.md): knocks, openings, firm pushes and an hour of normal life on two openings. Expect to change the numbers above.
- 24 hours with the screen off, and battery use.
- Whether the mount holds, and setup takes under 5 minutes.
- A push alert arriving, which needs a real Firebase project.

## Differences from the step

- Events wait in the database's own offline store, not in Room, as person events do.
- The weakest path still assumes a sensor notices 9 openings in 10. There is no measured rate to use yet.
- Alerts name the phone ("Strong impact on Front door"), so name it after its door.
