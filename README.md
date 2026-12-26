# NetProtect

A home security system made from old phones. Camera phones record and look for people, a phone with a broken camera can feel knocks on a door, and a 3D model of the home shows what the cameras can't see and the easiest way in.

**This is a portfolio project, not a certified alarm. It has only been tested on emulators and in a desktop browser, never on real old phones.** It doesn't replace emergency services, smoke alarms or safe locks.

| Simulated intruder | What the cameras see | Replay in 3D |
|---|---|---|
| ![A made-up home in 3D with the intruder at a bedroom window](docs/images/simulation.png) | ![A floor plan showing seen and unseen floor](docs/images/coverage.png) | ![A simple figure walking in a 3D house](docs/images/people.png) |

All three pictures are of made-up homes. There is no demo video yet.

## Try the 3D demo

You need [Node.js](https://nodejs.org) 24. No account, phone or cloud service is needed.

```sh
git clone https://github.com/manaskesarla/netprotect.git
cd netprotect/house
npm ci
npm run dev
```

Open the address it prints and add `#demo` to the end. Press **Play** to watch the intruder, then **Fix this route**.

To draw your own home, open the address without `#demo`. **Menu → Example house** gives you a start.

## The Android app

Building and testing it, with local Firebase emulators, is described in [docs/development.md](docs/development.md). There is no real Firebase project yet, so a release build can't sign in, and phones away from the computer can't be used.

## How it fits together

```mermaid
flowchart LR
  subgraph Home
    C[Camera phones] -- sealed last 30 s, local Wi-Fi --> K[Another paired phone]
    V[Vibration phone]
  end
  C & V & K -- events and clips --> F[(Firebase: sign-in, database, files, functions)]
  F --> O[Owner's phone: alerts, timeline, 3D house]
  C -- live video and positions, WebRTC --> O
```

The house plan, camera positions and weakest path are readable by the owner only. The camera phones never get them.

## What has been measured

| Measurement | Result | Where |
|---|---|---|
| Recording, person detection and a live server together | 28.7 frames a second, 1 dropped, about 2 minutes, Android 15 emulator | [camera test](docs/results/camera-test.md) |
| Opening live view | 3.1 s, 17 frames a second, camera and viewer on one emulator | [live view](docs/results/live-view.md) |

Not measured: detection accuracy, position accuracy, battery, heat, long runs and cost. See [every journey and what is known about it](docs/results/journeys.md), the [security review](docs/results/security-review.md) and the [72-hour test](docs/results/72-hour-test.md) (not run).

## Built with

Written for this project: the Android app (Kotlin, Compose), the 3D house (TypeScript) and the server functions and access rules. It builds on CameraX, LiteRT with the SSD MobileNet v1 model, WebRTC, Firebase, ZXing, AndroidX and Three.js. Versions and licences are in [tools.md](docs/results/tools.md).

## Known limits

- Detection, coverage, positions and path scores can be wrong.
- Push notifications have never been delivered: that needs a real Firebase project.
- Old phones may no longer get security updates. Use a separate guest network if you can, and check that the phones can still reach each other.
- One floor, up to 5 phones, Android 7.0 or newer.
- Other apps, such as AlfredCamera, already turn old phones into cameras. No feature here is claimed to be the first of its kind.

## Next steps

Test on real phones, measure the results above, run for 72 hours, and only then release version 1.0.0. The [demo script](docs/demo.md) and [draft release notes](docs/release-notes.md) are ready for that.

The [project plan](docs/README.md) lists every step.
8
