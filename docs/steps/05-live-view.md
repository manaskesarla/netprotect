# Step 5: Live view

**Goal:** let the owner watch every camera from home or anywhere else.

- **Needs:** [step 2](02-qr-pairing.md) and [step 3](03-continuous-recording.md)
- **Used by:** steps 7, 15 and 16
- **Technology:** WebRTC, Firestore, Cloud Functions, a TURN relay

## How it works

1. The viewer asks a camera for a live session.
2. Both phones exchange connection details through Firestore.
3. WebRTC connects them directly where possible.
4. If the networks block that, encrypted video passes through the relay.

Firestore carries only connection messages, never video.

## Quality

| View | Starting quality |
|---|---|
| Grid | 320 × 240, 5 frames per second |
| One camera | 640 × 480, 15 frames per second |
| Weak or hot phone | Lowest quality, or a clear unavailable message |

The live picture uses the camera's analysis output from step 3. A sharper view is only possible on phones that can produce a larger analysis output without disturbing recording.

## Tasks

### 5.1 Stream on the same Wi-Fi

1. Turn camera analysis frames into WebRTC video frames.
2. Correct their rotation.
3. Drop old frames when the phone is busy, instead of building up a delay.
4. Show the stream on one viewer phone.

**Check:** a running clock shown to the camera is less than 2 seconds behind on the viewer.

### 5.2 Exchange connection details

Create a session record containing the viewer, camera, requested quality, state and expiry time.

1. Allow only an active household member to request it.
2. Allow only the chosen camera and viewer to exchange details.
3. Use the states `requested`, `connecting`, `live`, `ended` and `failed`.
4. Expire unused sessions after 60 seconds and delete old records.

**Check:** a user from another household can't read or join the session.

### 5.3 Connect from other networks

1. Choose a hosted relay or run one using coturn. Compare current prices first.
2. Create temporary relay passwords with a server function.
3. Never put a permanent relay password in the app.
4. Try a direct connection first, then use the relay.
5. Record how the connection was made, without recording video.

**Check:** force relay-only mode and watch over mobile data.

### 5.4 Build the single camera screen

1. Show the camera name, live label, connection quality and time.
2. Add full screen and picture fit controls.
3. Show loading, offline, overheated, permission and connection errors.
4. End the session when the user leaves.

**Check:** the camera stops sending within 10 seconds after the viewer closes.

### 5.5 Build the grid

1. Show up to five cameras in an adaptable layout.
2. Start only streams visible on screen.
3. Request grid quality.
4. Open one camera in higher quality when tapped, and pause the others.
5. Keep working cameras visible when another fails.

**Check:** five simulated streams don't make the viewer freeze.

### 5.6 Reconnect

1. Detect a lost connection.
2. Retry after 1, 2, 4 and 8 seconds.
3. Show "Reconnecting" over the last frame, marked as not live.
4. Offer a manual retry after the last attempt.

**Check:** moving between Wi-Fi and mobile data either reconnects or shows a clear error. It never presents an old frame as live.

### 5.7 Limit phone load

1. Allow two viewers per camera at first.
2. Lower live quality before recording quality.
3. Refuse a new stream when the phone is too hot.
4. Confirm recording has no new gaps during streaming.

**Check:** repeat step 3's recording test while opening and closing live view 20 times.

## Security

- The server checks membership every time a session is requested.
- Removing a phone or user also ends current sessions.
- WebRTC encrypts video on its way between phones.
- Logs contain session IDs and errors, never pictures or relay passwords.

## Tests

- Same Wi-Fi, different Wi-Fi, mobile data and relay-only
- Weak signal, network changes and a sleeping phone
- Signed-out, removed and wrong-household users
- Live view with recording and detection running

Record opening time, delay and data use in `docs/results/live-view.md`.

## Not in this step

Two-way talk, zoom, computer viewing and watching old footage.

## Done when

- [ ] A stream normally opens within 5 seconds. About 3 seconds on an emulator; not timed on real phones.
- [ ] Delay is normally below 2 seconds. Not measured.
- [ ] It works on mobile data and through the relay. Relay tried with emulators; mobile data not tried.
- [x] Recording continues without extra gaps. On an emulator.
- [x] Unauthorised users are refused by the server.

See [the results](../results/live-view.md).
