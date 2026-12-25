# Shared contracts

Every step reads and writes these formats. Keeping them stable is what allows steps to be built separately. The examples are starting points, to be finalised in step 0.

## Rules for all data

- IDs are random and never contain names, emails or phone numbers.
- Times are UTC in ISO 8601 format.
- Distances are in metres, angles in degrees, and temperatures in Celsius.
- Every record has a `version`, so formats can change safely.

### House coordinates

- `x` goes right and `y` goes down on the floor plan. Height is separate.
- The origin is the top-left corner of the plan.
- Yaw 0 points along `+x`, and yaw 90 points along `+y`.
- Pitch 0 is level, and negative pitch looks down.
- The first version supports one floor.

## Where shared data lives

| Location | Contents |
|---|---|
| `households/{householdId}` | `version`, `name`, `ownerId`, `createdAt`, `deleting` |
| `households/{householdId}/members/{userId}` | `version`, `role`, `joinedAt` |
| `users/{userId}` | `version`, `householdId` |
| `households/{householdId}/devices/{deviceId}` | The device format below, plus `active`, `health`, and the owner's `sensitivity` (`low`, `normal`, `high`) and `alertsOff` |
| `households/{householdId}/sessions/{sessionId}` | A live view: see below |
| `households/{householdId}/private/house` | `version`, `plan` (the house plan as JSON text), `ready`, `updatedAt` (ms), and `placements` (a JSON text list of [device placements](#device-placement), once cameras are placed). Owner only. |
| `households/{householdId}/private/weakest` | `version`, `result` (the last weakest path result as JSON text: the choices, routes with their points, times, openings and cost, and a fingerprint of the house and placements it was worked out for), `updatedAt` (ms). Owner only. |
| `households/{householdId}/clips/{clipId}` | The clip format below, plus `eventId`, `sizeBytes`, `thumbBytes` |
| `households/{householdId}/peers/{deviceId}` | `version`, `certificate` (SHA-256 of the phone's certificate), `score` (how fit it is to store copies), `at`. Phones only. |
| `households/{householdId}/keys/{sessionId}` | A black box key: `version`, `deviceId`, `key`, `createdAt`, `expiresAt`. That camera and the owner only. |
| `households/{householdId}/tracks/{eventId}` | Where people were in the picture during one visit: `version`, `eventId`, `deviceId`, `startedAt`, `expiresAt` (7 days), `width`, `height` of the upright picture, and `samples`, JSON text `[[msAfterStart, [box]]]`. A box is `[left, top, right, bottom, confidence]` as fractions of the picture. Written once by the camera, read by the owner only. |
| Storage: `households/{householdId}/clips/{clipId}.bin` | A sealed black box video |
| `households/{householdId}/usage/{YYYY-MM-DD}` | Bytes uploaded that day (UTC) |
| Storage: `households/{householdId}/clips/{clipId}.mp4` and `.jpg` | The video and its picture |
| `households/{householdId}/notifications/{eventId}` | Person alerts already sent. Server only. |
| `users/{userId}/tokens/{token}` | Where to push this user's alerts |
| `pairingCodes/{householdId}` | Hashed codes, expiry and use. Server only. |
| `pairingAttempts/{hashed address}` | Count of wrong codes. Server only. |

**All other household data goes under `households/{householdId}/`**, in the database and in storage. Deleting a household removes what is under that path, so data kept anywhere else would be left behind. `pairingCodes` is the exception, and deletion removes it by name.

A paired phone signs in as `device_{deviceId}`, with `householdId` and `deviceId` in its token. **Every rule that lets a phone in must also check that its record has `active` set to true**, as `isActiveDevice()` does.

## Device

```json
{
  "version": 1,
  "deviceId": "dev_a1",
  "householdId": "home_01",
  "name": "Hallway phone",
  "role": "camera",
  "status": "online",
  "lastSeenAt": "2026-12-22T10:00:00Z"
}
```

- `role`: `camera`, `vibration` or `viewer`
- `status`: `online`, `offline` or `overheated`
- In the database, `lastSeenAt` is a server timestamp. A paired phone updates it with each health report, and a phone silent for 3 minutes is offline.

## Health report

```json
{
  "version": 1,
  "deviceId": "dev_a1",
  "at": "2026-12-22T10:00:00Z",
  "batteryPercent": 82,
  "charging": true,
  "batteryTemperature": 34.5,
  "freeStorageGb": 11.2,
  "recording": true,
  "healthState": "normal",
  "stoppedForHeat": false
}
```

- A paired phone sends a report every minute, and at once (but at least 10 seconds apart) when charging, recording or the health state changes. Only the latest is kept, as `health` on the device record.
- `batteryPercent` and `batteryTemperature` are `null` when the phone can't read them.
- `healthState`: `unknown`, `normal`, `warm`, `hot` or `too_hot`
- `detection` (optional): `off`, `on` or `paused`
- `horizontalFov` and `verticalFov` (optional): the camera's estimated angles of view in degrees, sent once the phone has recorded

## House plan

```json
{
  "version": 1,
  "householdId": "home_01",
  "wallHeight": 2.5,
  "rooms": [
    { "id": "hall", "name": "Hall", "polygon": [[0, 0], [4, 0], [4, 3], [0, 3]] },
    { "id": "bedroom", "name": "Bedroom", "polygon": [[4, 0], [8, 0], [8, 3], [4, 3]] }
  ],
  "openings": [
    { "id": "front_door", "type": "door", "from": [0, 1], "to": [0, 2], "connects": ["outside", "hall"], "openSeconds": 10 },
    { "id": "bedroom_door", "type": "door", "from": [4, 1], "to": [4, 2], "connects": ["hall", "bedroom"], "openSeconds": 2 }
  ],
  "obstacles": [
    { "id": "wardrobe", "polygon": [[7, 0], [8, 0], [8, 1], [7, 1]], "height": 2.0 }
  ]
}
```

An obstacle's ID starts with its kind: `wardrobe`, `bed`, `sofa`, `table` or `box`. A plan with mistakes is stored as a draft with `ready: false`, and must not be used for calculations.

Walls are the edges of each room, except where there is an opening. `openSeconds` is an estimate the owner can change.

## Device placement

```json
{
  "version": 1,
  "deviceId": "dev_a1",
  "position": [0.2, 0.2],
  "height": 2.0,
  "yaw": 35,
  "pitch": -20,
  "horizontalFov": 65,
  "verticalFov": 50,
  "rangeMetres": 8,
  "openingId": null
}
```

`yaw` is in degrees from the plan's +x axis towards +y. `pitch` is negative when the camera looks down.

A vibration phone sets `openingId` to the door or window it is attached to. Its camera fields are ignored.

A camera placement may also have `calibration`: `picture` (four points as fractions of the upright picture), `floor` (the same four on the plan, in metres), `width` and `height` of that picture, `pose` (`position`, `height`, `yaw`, `pitch` when calibrated) and `at` (ms). It is out of date once the pose or picture shape changes, or the phone reports movement.

## Event

```json
{
  "version": 1,
  "eventId": "evt_001",
  "householdId": "home_01",
  "deviceId": "dev_a1",
  "type": "person",
  "startedAt": "2026-12-22T10:00:00Z",
  "endedAt": "2026-12-22T10:00:12Z",
  "confidence": 0.87,
  "clipId": "clip_001"
}
```

- `type`: `person`, `knock`, `opened`, `forced_entry`, `tamper`, `overheat`, `offline` or `low_battery`
- `endedAt` is `null` while the event is still going on, such as a phone that is still offline.
- A `low_battery` event may also carry `batteryPercent`.
- A `person` event is written by the camera phone, which chooses its ID, so resending can't duplicate it. It has `endedAt: null` until the person has gone. The owner may add `notAPerson: true`.
- `knock`, `opened`, `forced_entry` and `tamper` are written by the vibration phone, once the movement is over, with `endedAt` already set. `confidence` says how far past the phone's limit the movement was; it is not a measured probability.
- The other types above are written by the server.
- `clipId` is `null` when there is no video.

## Clip

```json
{
  "version": 1,
  "clipId": "clip_001",
  "deviceId": "dev_a1",
  "startedAt": "2026-12-22T09:59:55Z",
  "durationSeconds": 22,
  "source": "person",
  "uploadStatus": "uploaded",
  "expiresAt": "2026-12-29T10:00:17Z"
}
```

- `source`: `person` or `black_box`
- A `black_box` clip is sealed: it adds `uploadedBy` (the phone that held the copy) and `encryption` (`{"method": "AES-256-GCM", "keyId": "bb_…"}`, never the key), has `thumbBytes: 0`, and is stored as `.bin`.
- A `tamper` event about a camera adds `reportedBy`, `reason` (`moved`, `covered`, `power_and_movement`, `battery`, `disappeared`) and `quiet`, which is true when nobody should be alerted.
- The owner sets `movingUntil` on a camera's device record to pause its movement alerts.
- `uploadStatus`: `waiting`, `uploading`, `uploaded` or `failed`
- The camera creates the record as `waiting`; only server functions change or delete it. `requestUpload` must approve a clip before storage accepts it, and `finishUpload` checks the files before marking it `uploaded`.
- `note: "daily_limit"` means the household's daily allowance was used up.
- A long event has several clips, all with its `eventId`. The event's `clipId` names the first to arrive.

## Person position

```json
{
  "version": 1,
  "trackId": "track_17",
  "deviceId": "dev_a1",
  "at": "2026-12-22T10:00:03Z",
  "position": [2.4, 1.6],
  "roomId": "hall",
  "confidence": 0.74
}
```

`trackId` is temporary and does not identify who the person is. `position` is `null` when only the room is known.

## Vibration recording

```json
{
  "version": 1,
  "recordingId": "vib_knock",
  "deviceId": "dev_a3",
  "label": "knock",
  "synthetic": true,
  "sampleRateHz": 100,
  "samples": [[0.01, -0.02, 2.98]]
}
```

- `label`: `still`, `knock`, `door_opening` or `hard_impact`
- `samples`: `[x, y, z]` acceleration in m/s², with gravity removed
- `synthetic`: `true` when the values were calculated and not recorded on a phone

## Sample data

The [`sample-data`](../sample-data) folder holds these, with a JSON schema for each format in `sample-data/schemas`:

| Sample | Used by steps |
|---|---|
| A two-room house and a five-room house | 8, 9, 10, 11, 12, 15 |
| Placements for good and poor camera coverage | 9, 10, 11, 12, 15 |
| Health reports, including overheating and offline phones, and 20 minutes of them to replay | 4, 10 |
| A short staged video with a person, and one without | 6, 7 |
| Person positions moving between rooms | 15 |
| Recorded vibrations: still, knock, door opening, hard impact | 13 |

Use staged footage of people who agreed to it. Never commit real home layouts, real security footage or secret keys to the repo.

## Live view session

The server creates it for a household member (`requestLiveView`). Only that viewer and the chosen camera can read or add to it, and video never goes through it.

| Field | Written by | Meaning |
|---|---|---|
| `version`, `sessionId`, `householdId`, `deviceId`, `viewerId`, `quality`, `kind`, `createdAt`, `expiresAt` | Server | `quality` is `grid` or `single`; `kind` is `live`, `recordings` or `positions`. An unused session expires after 60 seconds. |
| `state` | All | `requested`, `connecting`, `live`, `ended` or `failed`. An ended or failed session stays that way. |
| `offer`, `cameraCandidates`, `seenAt`, `error` | Camera | WebRTC connection details. `seenAt` is refreshed while it serves the session. |
| `answer`, `viewerCandidates`, `path` | Viewer | `path` is `direct` or `relay`. |

A `recordings` session carries older footage over a data channel. The camera sends `{"periods": [[fromMs, toMs]]}`; the viewer asks `{"get": fromMs}`; the camera replies `{"file": bytes, "from": ms}`, the video in binary pieces and `{"done": true}`, or `{"missing": true}`.

A `positions` session carries no video. The camera sends `{"boxes": [box], "at": ms, "w": width, "h": height}` about twice a second; the viewer may ask `{"still": true}` and gets `{"still": base64Jpeg, "w": width, "h": height}`.

Each camera takes at most two viewers. Records are deleted about 10 minutes after they stop being used.

## Security and privacy rules

- Only household members can read household data. The server enforces this, not just the app.
- The house plan, placements and weakest path results are **owner-only**, because they would help a burglar.
- Traffic is encrypted in transit, and cloud clips are encrypted at rest.
- Pairing codes work once and expire quickly.
- The owner can remove a phone and immediately end its access.
- Camera phones always show that they are recording.
