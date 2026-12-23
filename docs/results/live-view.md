# Live view (step 5)

**Status: tried on emulators only.** No real phones or mobile data yet.

## What was measured (2026-12-23)

| Setup | Opening time | Frame rate | Connection |
|---|---|---|---|
| Camera and viewer on one Android 15 emulator | 3.1 s | 17 fps | Direct |
| The same, relay-only through coturn on the computer | 1.0 s | 17 fps | Relay |
| Android 15 camera, Android 7.0 viewer, relay-only | not timed | 5 fps grid, 15 fps single | Relay |
| The same, normal build | not timed | 5 fps grid, 15 fps single | Direct or relay |

Also checked on one emulator: 22 streams opened and closed in turn, the camera stopped sending within 10 seconds of the viewer closing, the viewer stopped saying "live" once recording stopped, and the recording had no gap of 700 ms or more.

Not measured: delay (the running-clock check), data use, weak signal, switching between Wi-Fi and mobile data, five cameras at once, and a sleeping phone.

## Limit

A phone can be watched only while it is recording. Android doesn't let an app start the camera from the background, so an idle phone can't be woken to stream.

## Relay choice

Prices looked up on 2026-12-23. Check them again before paying.

| Option | Price | Notes |
|---|---|---|
| Cloudflare Realtime TURN | $0.05 per GB, first 1,000 GB free | Cheapest hosted option found. Only traffic sent from the relay to a phone is charged. [FAQ](https://developers.cloudflare.com/realtime/turn/faq/) |
| Twilio | about $0.40 per GB and up | From third-party summaries |
| Self-hosted coturn | The cost of a server | You run and patch it |

**Suggested:** Cloudflare. No account or server has been set up. The server code supports Cloudflare and coturn; only coturn has been tried.

## To check on real phones

1. Same Wi-Fi: point the camera at a running clock. The viewer should be less than 2 seconds behind.
2. Mobile data, then a build with `-PrelayOnly=true`.
3. Move the viewer between Wi-Fi and mobile data.
4. Repeat step 3's recording test while watching.
