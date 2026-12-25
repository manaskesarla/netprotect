# NetProtect project plan

NetProtect turns unused phones into a home security system. It shows what the cameras can't see, finds the easiest way in, and saves the evidence even if a phone is stolen.

This is a sustainability portfolio project. It is not a public product yet.

## Documents

| Document | What it covers |
|---|---|
| [Shared contracts](shared-contracts.md) | The data formats every step uses, and the sample data that lets steps be built separately |
| [Step files](#step-map) | A separate, detailed file for each step |

## How it works

1. The owner creates a household account.
2. They install the app on each old phone and scan a QR code to add it.
3. Each phone gets a job: camera, or vibration sensor if its camera is broken.
4. The owner watches the home from any signed-in phone, and later from a computer.

## Standout features

| Feature | What the user sees | Step |
|---|---|---|
| Living 3D house | People appear as moving figures in a 3D model of the home | 8, 15 |
| Fog of war | Areas no camera can see are dark | 9, 10 |
| Weakest path score | The easiest route to a room, with a score | 11 |
| Burglar simulation | A virtual intruder walks that route in 3D | 12 |
| Vibration sensor | A phone on a door or window frame detects knocks and forced entry | 13 |
| Black box | The last 30 seconds survive if a phone is grabbed or dies | 14 |

## Decisions

**Confirmed**

- Android first, iPhone later. One app with camera and viewer modes.
- Recording runs continuously between Start and Stop, with a visible recording indicator.
- Alerts are for people only. Vibration and tamper alerts are added by steps 13 and 14.
- Live viewing works from anywhere, with all cameras in one grid.
- The owner has full access and can later invite viewers.

**Assumed: change these before step 0 if they are wrong**

- Up to 5 phones per household.
- Full recordings stay on the camera phone. Clips containing people go to the cloud and are kept for 7 days.
- Audio recording is off by default, because recording conversations has stricter rules in many places.

### Why full recordings stay on the phone

At 1 Mbps, one camera produces about 10.8 GB a day, or 76 GB in 7 days. Five cameras would produce about 378 GB a week.

Many old phones can't hold 7 days either. Each phone therefore keeps as much as its storage allows and deletes the oldest footage first. **The 7-day promise applies to person clips in the cloud, not to full recordings.** At 0.3 Mbps, 7 days needs about 23 GB per phone, with lower picture quality.

## Step map

"Needs" is what the finished feature depends on. Steps can still be built and tested alone using the [sample data](shared-contracts.md#sample-data).

| Step | Name | Needs | Can be built alone with sample data |
|---|---|---|---|
| 0 | [Foundations](steps/00-foundations.md) | - | Yes |
| 1 | [Household account](steps/01-household-account.md) | 0 | Yes |
| 2 | [QR pairing](steps/02-qr-pairing.md) | 1 | Yes, with a test household |
| 3 | [Continuous recording](steps/03-continuous-recording.md) | 0 | Yes, on one phone |
| 4 | [Phone health](steps/04-phone-health.md) | 2, 3 | Yes, on one phone |
| 5 | [Live view](steps/05-live-view.md) | 2, 3 | Yes, with two test phones |
| 6 | [Person detection and alerts](steps/06-person-detection.md) | 2, 3 | Yes, with a test video |
| 7 | [Cloud clips and playback](steps/07-cloud-clips.md) | 2, 3, 5, 6 | Yes, with a test clip |
| 8 | [3D house builder](steps/08-house-builder.md) | 0 | Yes, no phones needed |
| 9 | [Coverage map](steps/09-coverage-map.md) | 8 | Yes, no phones needed |
| 10 | [Fog of war](steps/10-fog-of-war.md) | 9, 4 | Yes, no phones needed |
| 11 | [Weakest path score](steps/11-weakest-path.md) | 9 | Yes, no phones needed |
| 12 | [Burglar simulation](steps/12-burglar-simulation.md) | 11 | Yes, no phones needed |
| 13 | [Vibration sensor](steps/13-vibration-sensor.md) | 2, 6, 8 | Yes, on one phone |
| 14 | [Black box](steps/14-black-box.md) | 2, 3, 6, 7 | Yes, with two test phones |
| 15 | [Living 3D house](steps/15-living-3d-house.md) | 5, 6, 8, 9 | Yes, with recorded positions |
| 16 | [Complete demo](steps/16-complete-demo.md) | All | No |

### Suggested order

1. **Foundations:** step 0.
2. **Working cameras:** steps 1-7.
3. **Standout demo:** steps 8-12.
4. **Smarter phones:** steps 13-15.
5. **Finish:** step 16.

For an early impressive demo, do steps 8-12 straight after step 0. They need no cameras or cloud.

## Working on a step

1. Read the step file and the shared contracts it names. Work through its small tasks in order.
2. Build it on its own branch, using sample data for anything unfinished.
3. Run each task's check, then complete every "Done when" item.
4. If a shared format must change, update the contracts document in the same change.

## Later ideas

- Invited viewers, iPhone support, and viewing on a computer
- Two-way talk, siren, flashlight, night mode and zoom
- Private hours for chosen cameras
- Fall detection using stick figures
- Signed clips that reveal later edits
- Sharing ML work between phones, with the newest phone helping the oldest
- Building the 3D house from a video walk-through
- Smart alert ranking, and sonar as an experiment

Steps 0 to 15 are built. Step 16 is partly done: what needs real phones is listed as not run in [journeys](results/journeys.md).
