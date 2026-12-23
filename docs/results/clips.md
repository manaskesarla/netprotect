# Cloud clips and playback (step 7)

**Status: works on emulators. Nothing has been tried on a real phone or a real Firebase project.**

## How it works

- A visit keeps the recording files it needs. The camera copies the frames from 5 seconds before to 5 seconds after into a clip, without encoding again. Long visits become 60-second clips.
- The server approves each upload, then checks the files that arrived. A household may upload 2 GB a day; after that, clips wait on the camera phone.
- There are no download links. The owner's phone fetches clips through the storage rules.
- Older footage is not uploaded. The camera cuts the minute the owner asks for and sends it over an encrypted WebRTC data channel.

## Checked (2026-12-23)

- Emulator, Android 15: a visit became one clip, waited while Wi-Fi was off, then uploaded once. The owner downloaded it and it played.
- Two emulators through a local relay: the owner saw the camera's recorded times and played a section.
- Server tests: strangers, other households and removed phones are refused; wrong sizes are rejected; the daily limit, deletion and expiry work.
- Clip cutting on Android 7.0 and 15 with generated videos.

## Before using a real project

1. Apply the 8-day backstop to the storage bucket: `gcloud storage buckets update gs://BUCKET --lifecycle-file=firebase/storage-lifecycle.json`
2. Deploy the Firestore indexes, which the timeline filters need.
3. Allow the storage rules to read Firestore. Firebase asks when the rules are first deployed.

## Limits

- Older footage needs the camera phone to be online **and recording**, one minute at a time.
- A camera phone's clock is not compared with server time. A badly wrong clock gives wrong times, and more than a day ahead stops uploads.
- Not tested: a phone restart during an upload, a phone with very little storage, and a clip played while its real camera phone is off.
- Android may delay uploads on a phone with battery saving turned on.
