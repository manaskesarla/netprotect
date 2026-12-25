# Step 14: Black box

**Goal:** save the last 30 seconds from a camera, even if someone grabs it or switches it off.

- **Needs:** steps [2](02-qr-pairing.md), [3](03-continuous-recording.md), [6](06-person-detection.md) and [7](07-cloud-clips.md)
- **Used by:** step 16
- **Technology:** Kotlin, local network discovery, encrypted connections, AES-GCM, WorkManager

## The main idea

A phone can't send its evidence after it has been switched off. It must share the video beforehand.

```text
Camera A encodes video -> Encrypts 1-second pieces -> Phone B keeps the newest 30 seconds
Camera A disappears    -> Phone B locks its copy   -> Uploads it -> Owner is alerted
```

Phone B stores the video, but can't watch it.

## Starting settings

| Setting | Value |
|---|---|
| Piece length | 1 second |
| Buffer | 30 seconds per camera |
| Connection check | Every second |
| Lock the copy | After 3 seconds without a response |
| Send disappearance alert | After 15 seconds without reconnecting |

At 1 Mbps, 30 seconds uses about 4 MB per camera.

## Tasks

### 14.1 Create the rolling buffer

1. Take encoded video from step 3. Don't encode it again.
2. Split it at the 1-second keyframes.
3. Give each piece a session ID, sequence number and time.
4. Save the video setup information needed for playback once per session.
5. Remove pieces older than 30 seconds.

**Check:** the buffer can be turned into a playable video at any moment.

### 14.2 Encrypt each piece

1. Create a new random key for each recording session.
2. Use AES-GCM, a standard method that hides data and detects changes.
3. Never use the same key and nonce twice. A nonce is a unique number used for each encryption.
4. Register the key securely in the household before recording is protected.
5. Let the owner and camera read it, but not the phone storing the copy.
6. Protect the key on the camera using Android Keystore.

**Check:** the storage phone can't play a saved file, and changing one byte makes it fail verification.

### 14.3 Find another phone

1. Discover NetProtect phones on the same Wi-Fi.
2. Confirm that each is an active member of the household before connecting.
3. Prefer a charging phone that is cool, has space and is in a different room.
4. Choose a backup phone as well.

**Check:** an unknown phone on the same Wi-Fi is refused.

### 14.4 Copy continuously

1. Open an encrypted connection to the chosen phone.
2. Send each piece as soon as it is ready.
3. Confirm the latest sequence number received.
4. If the network is slow, drop unsent old pieces before new ones.
5. Move to the backup phone when the first is unavailable.
6. Show "Protected" only while recent copies are being confirmed. Otherwise, show "Not protected".

**Check:** the second phone is normally no more than 3 seconds behind.

### 14.5 Detect a problem on the camera

Create a tamper trigger when:

- the phone is lifted or moved sharply
- the picture suddenly becomes covered and stays that way for 3 seconds
- charging stops and movement happens within 5 seconds
- the battery reaches 3%

A power cut alone is not tampering.

**Check:** a lamp turning off doesn't count as covering the camera.

### 14.6 Detect a disappearance

1. The storage phone checks for new pieces and connection messages.
2. After 3 seconds without either, it locks the 30-second copy.
3. If the camera returns within 15 seconds, it keeps the locked copy for 10 minutes without alerting.
4. If it doesn't return, it creates a tamper event.
5. A normal Stop sends a signed message first, so no event is created.
6. If all phones disappear together, treat it as a likely network failure and send one offline alert.

**Check:** force-stopping, switching off and disconnecting the camera give the expected results.

### 14.7 Save and upload

1. Copy the locked pieces outside the rolling buffer.
2. Upload the encrypted video from the storage phone.
3. Let the original camera upload it too if it still works, using the same clip ID.
4. Keep one verified copy and avoid duplicates.
5. Retry later if there is no internet.

Before building this, add an optional `encryption` section to the [clip format](../shared-contracts.md#clip). It needs the method and key ID, but never the key itself.

**Check:** the clip uploads after the original camera is switched off.

### 14.8 Let the owner watch it

1. Send "Hallway phone was moved or disconnected".
2. Download the encrypted clip and its key after checking access.
3. Decrypt it on the viewer phone and make it playable.
4. Show the last known time, location and reason.
5. Delete the temporary decrypted copy after viewing.

**Check:** another household can't access the video or key.

### 14.9 Prevent false alarms

1. Add "I'm moving this phone", which pauses movement alerts for 5 minutes.
2. Allow only the owner to use it from their own phone.
3. Show the remaining time and restart protection automatically.
4. Keep copying video during the pause.

**Check:** moving the phone during the pause doesn't alert, but moving it afterwards does.

## Limits to tell the user

- Two working phones are needed.
- The newest 1-3 seconds may be lost.
- If the Wi-Fi router stops, phones normally can't copy to each other.
- Some routers block phones from seeing each other. Setup must test this.
- If every phone is taken, only footage already uploaded survives.

## Tests

Use a local test clip and two phones first. Then test:

- app force-stop, sudden power-off and Wi-Fi loss
- storage phone loss and change to the backup
- low storage and a slow network
- wrong household, changed data and reused messages
- 24 hours of copying while recording and detecting

Record lost seconds, false alerts, battery and heat in `docs/results/black-box.md`.

## Not in this step

Direct phone-to-phone Wi-Fi, legal evidence claims or audio.

## Done when

- [ ] After a force-stop, the last 30 seconds survive, missing no more than 3.
- [x] The storage phone can't watch the clip.
- [x] A normal Stop creates no alert. On an emulator.
- [ ] The owner can watch the clip after the camera is gone.
- [x] The app clearly shows when protection isn't working. On an emulator.

See [the results](../results/black-box.md).
