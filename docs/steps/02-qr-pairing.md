# Step 2: QR pairing

**Goal:** add an old phone to the household in under a minute, without entering the owner's password on it.

- **Needs:** [step 1](01-household-account.md)
- **Used by:** steps 4-7 and 13-15
- **Technology:** Cloud Functions, Firebase custom sign-in tokens, a QR library, CameraX

## What the user sees

1. The owner taps "Add phone" and a QR code appears.
2. On the old phone, they tap "Use as camera" and scan it.
3. They name the phone, such as "Hallway".
4. It appears on the owner's screen as online.

A phone with a broken camera uses a typed code instead.

## Data

| Record | Main fields |
|---|---|
| `pairingCodes/{id}` | Household ID, hashed code, expiry time, used time |
| `households/{id}/devices/{deviceId}` | The [device format](../shared-contracts.md#device), plus `active` |

Apps can't read `pairingCodes` directly.

## Tasks

### 2.1 Create pairing codes

1. Add a server function called `createPairingCode`, for the owner only.
2. Create a long random QR secret and a separate 8-character typed code.
3. Leave out easily confused characters, such as `0`, `O`, `1` and `I`.
4. Store only hashes of both, with a 5-minute expiry.
5. Cancel the previous unused code when a new one is made.

**Check:** a non-owner is refused, and the original secret isn't in the database.

### 2.2 Show the QR code

1. Put only the app name, format version and secret in the QR code.
2. Show the typed code and a countdown below it.
3. Offer a new code after expiry.
4. Block screenshots of this screen.

**Check:** the QR code contains no name, email or household details.

### 2.3 Scan or type the code

1. Explain why camera access is needed before asking for it.
2. Scan only NetProtect QR codes and ignore others.
3. Add "Type code instead".
4. If permission is denied, keep the typed option available.

**Check:** both methods work, including with camera access denied.

### 2.4 Join the household

1. Add a server function called `redeemPairingCode`.
2. In one transaction, check the code, its expiry, whether it was used, and the phone limit.
3. Mark it used and create the device.
4. Return a sign-in token that identifies this phone as a device, not as the owner.
5. Limit repeated wrong attempts.

**Check:** when two phones use one code at once, only one joins.

### 2.5 Choose the phone's job

1. Check for a working camera and motion sensor.
2. Offer `camera` or `vibration`, based on what works.
3. Suggest names such as Hallway, Kitchen and Front door.
4. Save the job and name.

**Check:** a phone with no camera isn't offered the camera job.

### 2.6 Show and manage phones

1. List each phone's name, job, status and last seen time.
2. Let the owner rename a phone.
3. Explain what happens to its recordings before removing it.

**Check:** changes appear on both phones without reopening the app.

### 2.7 Remove access immediately

1. Set the device to inactive on the server.
2. Make every database and storage rule check that the device is active. Existing sign-in tokens can otherwise work until they expire.
3. Cancel its future sign-ins.
4. On the removed phone, stop NetProtect services and return to the start screen.
5. Ask before deleting recordings stored on that phone.

**Check:** a removed phone is refused by the server, even using its old token.

## Phone limit

The limit is 5 active camera or vibration phones. Signed-in viewer phones don't count. Keep the number in one server setting so it can be changed later.

## Tests

- Valid, used, expired, cancelled and made-up codes
- Two phones racing for the fifth place
- Lost internet immediately after a code is accepted
- A removed phone attempting to read, write and upload

## Problems to expect

| Problem | Response |
|---|---|
| The reply is lost after joining | Let the same installation safely retry for a short time |
| The phone's clock is wrong | Check expiry using server time |
| The app is reinstalled | Pair it as a new device and let the owner remove the old one |

## Not in this step

Inviting people. This step connects phones, not family members.

## Done when

- [ ] QR and typed pairing both work. (Typed pairing works. Scanning a QR code with a real camera is not tried.)
- [ ] Pairing takes under one minute in a normal test. (Needs two real phones.)
- [x] Used and expired codes are refused.
- [x] A sixth camera or sensor phone is refused.
- [x] A removed phone loses access immediately.

Checked against the local Firebase emulators. Asking about saved recordings on a removed phone (task 2.7) waits for step 3, which creates them.
