# Step 1: Household account

**Goal:** the owner can create a household, sign in, and trust that nobody else can see its data.

- **Needs:** [step 0](00-foundations.md)
- **Used by:** steps 2-7 and 13-15
- **Technology:** Firebase Authentication, Firestore, Cloud Functions, Compose

## What the user sees

1. They sign up with an email address and password.
2. They name their household, such as "Home".
3. They see an empty "My cameras" screen with an "Add phone" button.

## Data

| Location | Contents | Who can read it |
|---|---|---|
| `households/{householdId}` | Name, creation time, owner ID | Household members |
| `households/{householdId}/members/{userId}` | Role and joined time | Household members |
| `users/{userId}` | Current household ID | That user |

For now, the only member role is `owner`. The server alone can create or change roles.

## Tasks

### 1.1 Build the sign-up and sign-in screens

1. Add email and password fields, with a show-password control.
2. Add sign up, sign in and "Forgot password".
3. Disable the button while a request is running.
4. Show useful errors for a weak password, incorrect details and no internet.
5. Don't reveal whether an email is registered in sign-in or reset errors.

**Check:** each error can be produced using the emulator.

### 1.2 Send a verification email

1. Send it after sign-up.
2. Show a screen with "I've verified" and "Resend" buttons.
3. Require verification before pairing a phone.

**Check:** an unverified test user can't move on to pairing.

### 1.3 Create the household

1. Add a server function called `createHousehold`.
2. Check that the user is signed in, verified and doesn't already have a household.
3. Create the household, owner membership and user record in one transaction.
4. Make repeated requests return the same household, in case the user taps twice.

**Check:** two requests at once create only one household.

### 1.4 Write access rules

1. Deny everything by default.
2. Allow members to read their household.
3. Allow only the owner to change its name.
4. Block the app from changing owner IDs or roles directly.

**Check:** automated tests cover a signed-out user, the owner, and an owner of another household.

### 1.5 Build the home screen

1. Show the household name and an empty state.
2. Add "Add phone", which step 2 will complete.
3. Add settings with sign out and delete household.
4. Show saved information when offline, with an "Offline" label.

**Check:** restarting the app returns the user to this screen without signing in again.

### 1.6 Sign out safely

1. Ask for confirmation.
2. Clear household information saved on the viewer phone.
3. Return to the start screen.

**Check:** the previous household does not flash on screen after signing out.

### 1.7 Delete a household

1. Explain exactly what will be deleted and that it can't be undone.
2. Ask the owner to sign in again and type the household name.
3. Block device access first.
4. Delete clips, events, devices, house plans, memberships and the household on the server.
5. Make the job safe to retry if it stops halfway.

**Check:** no records or files remain for a deleted test household. Extend this test whenever a later step adds a new type of data.

## Tests

- Unit tests for form checks and error messages
- Emulator tests for every access rule
- A full test: sign up, create a household, restart, sign out and sign in
- Two sample households trying to read and edit each other

## Problems to expect

| Problem | Response |
|---|---|
| Internet drops during setup | Let the user retry without making a duplicate |
| Sign-in expires | Ask them to sign in again and return to the same screen |
| Deletion partly fails | Keep access blocked and continue the job |

## Not in this step

Invited viewers, social sign-in and more than one household per person.

## Done when

- [x] The owner stays signed in after a restart.
- [x] One owner can't read or change another household.
- [x] Double-tapping doesn't create duplicates.
- [x] Password reset works.
- [x] Deletion removes all test data.

Checked against the local Firebase emulators on Android 7.0 and 15 emulators. A real Firebase project, real emails and a real phone have not been tried.
