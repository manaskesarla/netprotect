# Complete journeys

**None has been run on real phones.** "Emulator" means an automatic test on an Android 15 emulator, with stand-ins for what an emulator can't do. These are separate tests of the parts, not one run of the whole journey.

| Journey | Expected | What is known | Real phones |
|---|---|---|---|
| Person enters the hall | Alert, cloud clip and 3D figure | Emulator: event, clip and positions each pass, with a photo or a pretend finder. No notification has ever been delivered, and the figure has not been watched on a phone. | Not run |
| Someone knocks on the door | Vibration event at the right opening | Emulator: passes with made-up movement. | Not run |
| A camera loses power | It continues on battery | Not tested. | Not run |
| Wi-Fi stops and returns | Recording continues, events upload later | Emulator: an event and a clip made offline arrived once after reconnecting. | Not run |
| A camera is grabbed | Black box clip and tamper alert | Emulator: passes with made-up movement and a second phone played by the test. No notification delivered. | Not run |
| A camera goes offline | Its area becomes foggy | Unit and browser tests, and a stand-in camera on the emulator that stops recording. | Not run |
| The suggested move is used | Coverage and weakest path update | Unit and browser tests. | Not run |
| A phone is removed | It loses access at once | Emulator and access tests pass. | Not run |
