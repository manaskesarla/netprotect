# Step 7: Cloud clips and playback

**Goal:** let the owner watch person clips from any signed-in phone, even after the camera phone goes offline.

- **Needs:** [step 2](02-qr-pairing.md), [step 3](03-continuous-recording.md) and [step 6](06-person-detection.md). Task 7.7 also needs [step 5](05-live-view.md).
- **Used by:** steps 14 and 16
- **Technology:** MediaMuxer, WorkManager, Cloud Storage, Firestore, Android Media3

## What is stored where

| Video | Location | How long |
|---|---|---|
| Full recording | Camera phone | Until storage is needed |
| Person clip | Camera phone and cloud | 7 days in the cloud |

## Tasks

### 7.1 Protect the needed footage

1. When a person event starts, find the recording files from 5 seconds earlier.
2. Mark them as protected.
3. Keep protecting new files until 5 seconds after the event ends.
4. Wait for the final file to be completed.

**Check:** automatic storage cleanup doesn't delete files needed by an active event.

### 7.2 Create the clip

1. Join the recording files without encoding the video again.
2. Start at the closest keyframe before the requested time.
3. Split events longer than 60 seconds into several clips.
4. Create a small thumbnail.
5. Test that the finished file opens before removing protection.

**Check:** the clip includes about 5 seconds before and after the person, with correct times.

### 7.3 Queue the upload

1. Add a Room table with the clip ID, file, attempts and [upload status](../shared-contracts.md#clip).
2. Use WorkManager so uploads continue after an app or phone restart.
3. Upload to `households/{householdId}/clips/{clipId}.mp4`.
4. Use the clip ID as the unique job name.
5. Retry with longer waits after each failure.
6. Add a Wi-Fi-only option, turned on by default.

**Check:** turn off Wi-Fi halfway through. The upload later finishes once.

### 7.4 Save the clip record

1. Save the record as `waiting` when the clip is created.
2. Let a server function check the file's household, type and size.
3. Mark it `uploaded` only after that check.
4. Set its expiry to 7 days after recording.

**Check:** a missing or oversized file never appears as playable.

### 7.5 Protect cloud files

1. Allow only active household members to read clips.
2. Allow a camera to upload only its own expected clip.
3. Don't let the app overwrite finished clips.
4. Avoid public or permanent links.

**Check:** automated tests refuse signed-out, wrong-household and removed users.

### 7.6 Build the timeline

1. List events from newest to oldest, loading 20 at a time.
2. Add camera, date and event type filters.
3. Show the thumbnail, camera, time and length.
4. Show "Waiting to upload" when a clip isn't ready.
5. Add play, pause, seek, speed and full screen controls.

**Check:** a clip plays when its camera phone is switched off.

### 7.7 Play full recordings

1. Request a list of recorded times from an online camera phone.
2. Show available and missing periods on a time bar.
3. Send only the requested section through an authorised WebRTC connection.
4. Reuse the live view security checks.
5. Explain when footage is unavailable because the phone is offline or has deleted it.

**Check:** the owner can choose a time from an hour ago and watch it on another network.

### 7.8 Delete clips

1. Let the owner delete a clip after confirmation.
2. Run a server job every hour to remove expired files and records.
3. Add a storage rule that deletes anything left behind after 8 days.
4. Make deletion safe to repeat.

**Check:** an expired test clip disappears from storage and the timeline.

### 7.9 Watch cloud use

1. Show how many clips and how much storage the household uses.
2. Set a daily upload limit for the demo, such as 2 GB.
3. When it is reached, keep clips on the phone and tell the owner.

**Check:** a false-alert loop can't upload without limit.

## Tests

- Short, long and overlapping events
- App restart, phone restart and lost Wi-Fi during upload
- Low storage while making a clip
- Expired sign-in and removed devices
- Playback with the camera online and offline

## Problems to expect

| Problem | Response |
|---|---|
| The upload finishes but its reply is lost | Check for the same clip ID before uploading again |
| A phone clock is wrong | Compare it with server time and store the difference |
| Upload is slower than recording | Send thumbnails first and lower future clip quality |

## Not in this step

Computer viewing, video search and uploading all footage.

## Done when

- [ ] A clip plays with the original phone turned off. Playback never uses the camera phone, but this hasn't been tried with one switched off.
- [x] Offline clips upload later without duplicates. On an emulator.
- [x] Other households can't open them.
- [x] Deletion removes the file and its record.
- [x] The owner can play older footage from an online camera. On emulators, through a local relay; not across two real networks.

See [the results](../results/clips.md).
