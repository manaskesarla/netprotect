# Security and privacy review

Done on 25 December 2026, against local Firebase emulators. **No real project exists, so its settings, keys and service account permissions have not been reviewed.** This is a review by the project's own tools, not an outside audit.

## Fixed

| Problem found | Fix |
|---|---|
| Deleting a household left the owner's notification addresses in the database | Everything under the user record is deleted |
| Deleting a household only disabled the phones' accounts | They are deleted |
| Deleting a clip left the saved positions of that event | Deleted with it |
| A removed phone could still mark its own upload finished | Its record is checked |

## Access tests

`firebase/test/security.test.ts` fills a household with one record of every kind and tries to read, change, replace and delete each one as: nobody signed in, another owner, another household's phone, and a removed phone. It also tries the clip file and the server functions. All were refused. It then deletes the household and finds no record, clip file or phone account left.

## Repository and logs

- No keys, private keys, service account files or app configuration files found in the tracked files or the history (searched for common key formats).
- The houses, floor plans and screenshots are made up. The one photo of a person is a public-domain portrait used to test detection.
- Log lines in the app and functions carry IDs and error messages. None writes a picture, password or key. Error messages from libraries are passed through and were not inspected on a running phone.

## Packages

- `npm audit`: nothing in the web page, functions or sample data. 7 moderate warnings in the Firebase emulator tools, used only for testing; the offered fix is an older major version, so it was not taken.
- The main Android libraries were at their latest stable versions. ZXing was updated to 3.6.0 and Vite to its latest 8.4.

## Known limits

- Firebase App Check is not used, so anyone with the app's configuration can call the public functions. Wrong pairing codes are limited per address.
- Hashes of addresses that sent wrong pairing codes are kept and not yet cleaned up.
- The black box uses its own certificate check, pinned to the fingerprints in the household, in place of the system's.
- The black box key is held in the app's memory and private storage, not in Android Keystore.
- Debug builds allow unencrypted traffic to the local emulators. Don't give a debug build to anyone to use.
- Recordings on a camera phone are protected only by the phone's own lock and storage.
- Old Android versions may no longer get security updates.
