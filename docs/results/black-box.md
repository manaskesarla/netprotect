# Step 14: black box

Built and tested on one Android 15 emulator. **It has not been tried with two real phones on a real Wi-Fi network.**

## How it works

While a paired camera records, each second of the already encoded video is sealed with AES-256-GCM and sent over TLS to another paired phone that is recording or listening. That phone keeps the newest 30 seconds in memory and can't open them.

It saves and uploads its copy when the camera reports being moved, covered, unplugged and moved, or nearly out of battery, or when the camera is silent for 15 seconds. The owner gets "Hallway was moved or disconnected" and plays the clip from the timeline. The key is fetched by the owner's phone only, and the opened video is deleted after viewing.

Phones recognise each other by certificate fingerprints listed in the household. Anything else on the network is refused during the handshake.

## Settings used

| Setting | Value |
|---|---|
| Piece and buffer | 1 s and 30 s |
| Lock and alert | after 3 s and 15 s of silence |
| Moved | 2.5 m/s² or tilted 15°, after 15 s to put the phone in place |
| Covered | dark, shapeless picture for 3 s, after a sudden drop in light |
| New key | each recording, and daily. Deleted after 9 days |

The movement and covering numbers are guesses, not measured.

## Tested

- Sealing: the wrong key, a changed byte, a moved piece and another session all fail.
- End to end, with a second signed-in phone played by the test and the connection through a local relay the test can cut: a stranger is refused, a normal Stop raises nothing, lifting the phone saves a copy, lifting it during the owner's pause doesn't, cutting the connection saves a newer copy, the screen says "Not protected", the upload works, the storing phone can't read the key, and the owner's download plays.
- A phone announcing itself is found by network discovery, on one device.
- Access rules for keys, certificates, events, clips, files and the pause.
- All 28 device tests passed except one recording test in the full run, which then passed on its own. It failed with "removeObserver must be called on the main thread" while Compose's test clock was redrawing off the main thread. It did the same once in step 11.

## Still to do on real phones

- Force-stop and power-off, and count the seconds lost. Cutting the connection is only a stand-in.
- Discovery between two phones, and a router that keeps phones apart.
- Wi-Fi loss, a slow network, low storage and changing to a backup phone.
- False alerts from the movement and covering rules.
- 24 hours of copying while recording: battery and heat.
- Playing a saved clip from the timeline screen. The test opens the download with the same code, not through the screen.

## Limits and differences from the step

- The newest 1 to 3 seconds may be lost.
- A phone is not preferred for being in another room: phones can't read the house plan.
- The camera doesn't also upload its own copy. If no phone holds one, only the alert is sent, and the recording stays on the camera.
- The key is held in memory, not in Android Keystore. Until it reaches the server it is also in the app's private database on the camera.
- The 30 seconds are lost if the storing phone's app is killed before the copy is locked.
- The owner's pause covers movement alerts only. A camera that disappears during it is still reported.
