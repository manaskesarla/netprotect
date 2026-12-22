# Building and testing

You need Node.js 24, JDK 21 (Android), JDK 25 (Firebase emulators) and the Android SDK.

| Part | Commands |
|---|---|
| 3D web page | `cd house && npm ci && npm test && npm run build` |
| Sample data | `cd sample-data && npm ci && npm test && npm run validate` |
| Functions | `cd functions && npm ci && npm test` |
| Access rules | `cd firebase && npm ci && npm test` |
| Android app | `cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug` |

The Android build packages `house/dist`, so build the web page first.

## On a device or emulator

Start the emulators in one terminal (run `npm ci` in `functions` and `firebase` first):

```sh
cd firebase && npm run emulators
```

Then run the app tests:

```sh
cd android && ./gradlew :app:connectedDebugAndroidTest
```

The tests expect an Android emulator. A real phone can't use the address `10.0.2.2`.

The emulators use the project ID `demo-netprotect`, which needs no account and can't reach the cloud. Firestore is on port 8085.

## Old phones

The 3D page needs Android System WebView 61 or newer, with WebGL 2. Update WebView from the Play Store if the viewer asks you to.

## Real Firebase project

Not created yet. Before creating one and enabling paid features, review current prices and set a budget alert. An alert does not cap spending. Never commit `google-services.json` or service account keys.
