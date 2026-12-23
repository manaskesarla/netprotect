# Person detection (step 6)

**Status: the pipeline works on emulators. Accuracy has not been measured, and no push notification has been delivered.**

## Model

SSD MobileNet v1 trained on COCO (quantised, Apache 2.0, about 4 MB), run with LiteRT and packaged in the app. It was already in the camera test from step 0.

It was **not** compared with a second model: that needs the weakest real phone and labelled clips. Do both before trusting this choice.

## Settings

| Setting | Low | Normal | High |
|---|---|---|---|
| Model confidence needed | 0.65 | 0.5 | 0.4 |
| Part of the picture that must change to count as motion | 4% | 2% | 1% |

For all three: motion check 5 times a second at 160 × 120; model twice a second after motion or a match, otherwise every 30 seconds; a visit starts after 3 matches in 5 checks and ends after 10 seconds without a person; one notification per camera in 2 minutes. A hot phone checks half as often.

## Checked (2026-12-23)

- The model finds the person in one public-domain photo, also in turned frames.
- A made-up walk (that photo moving across an empty picture) gives one visit. `sample-data/videos/no-person.mp4` gives none.
- On an emulator, a visit seen by a recording phone became one event, and one seen offline arrived once after reconnecting. No recording gap of 700 ms or more.

## Still needed

1. Film at least 20 short staged clips, with permission, including `sample-data/videos/person.mp4`: daylight, dim light, partly hidden, far away, pets, curtains, empty room. Label when a person is visible and set a third aside.
2. Report people found and missed, false alerts per hour, and time to notification, with daylight and dim light separate.
3. Create a Firebase project and add its configuration, then check that a notification arrives within 10 seconds and that tapping it opens the event.

The app won't catch every intruder.
