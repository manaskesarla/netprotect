# Building and testing

You need Node.js 24, JDK 21 (Android), JDK 25 (Firebase emulators) and the Android SDK.

| Part | Commands |
|---|---|
| 3D web page | `cd house && npm ci && npm test && npm run build` |
| Sample data | `cd sample-data && npm ci && npm test && npm run validate` |
| Functions | `cd functions && npm ci && npm test` |
| Access rules and server functions, against the emulators | `cd functions && npm ci`, then `cd ../firebase && npm ci && npm test` |
| Android app | `cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` |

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

Debug builds use `10.0.2.2`, which is your computer as seen from an Android emulator. For a real phone on USB, run `adb reverse tcp:PORT tcp:PORT` for ports 9099, 5001 and 8085, then build with `-PemulatorHost=127.0.0.1`.

The Auth emulator sends no real email. Verification and password reset links are listed at `http://localhost:9099/emulator/v1/projects/demo-netprotect/oobCodes`.

The emulators use the project ID `demo-netprotect`, which needs no account and can't reach the cloud. Firestore is on port 8085.

## Old phones

The 3D page needs Android System WebView 61 or newer, with WebGL 2. Update WebView from the Play Store if the viewer asks you to.

## Real Firebase project

Not created yet, so release builds can't sign in. Before creating one and enabling paid features, review current prices and set a budget alert. An alert does not cap spending. Pairing also needs the functions service account to have the Service Account Token Creator role, so it can make sign-in tokens. Never commit `google-services.json` or service account keys.

## Live view and the relay

Without a relay, phones can only connect directly. To try one locally, install coturn and run it on the computer only:

```sh
turnserver -n --listening-ip=127.0.0.1 --relay-ip=127.0.0.1 --use-auth-secret \
  --static-auth-secret=local-test-only --realm=netprotect --allow-loopback-peers \
  --denied-peer-ip=10.0.0.0-10.255.255.255 --no-tls
```

Put `TURN_URLS=turn:10.0.2.2:3478` and `TURN_SECRET=local-test-only` in `functions/.env.local` (never committed), restart the Firebase emulators, and build with `-PrelayOnly=true` to force the relay. Keep the `--denied-peer-ip` line: without it, coturn's errors for unreachable private addresses stopped emulators connecting.

A public relay must not use `--allow-loopback-peers`, and should deny all private address ranges. For Cloudflare instead, set `CLOUDFLARE_TURN_KEY_ID` and `CLOUDFLARE_TURN_KEY_TOKEN`.
