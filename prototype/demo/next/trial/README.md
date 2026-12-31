# Trial of the join code and Bluetooth

Two small apps, for Android and iPhone, that try the riskiest parts of the [draft protocol](../PROTOCOL.md) with made-up contents. They need
no cards or Master, and are installed next to the demo app as **CTF trial**.

- **Show code** shows the largest hunters' code, a new one every 30 seconds. **Scan code** reads it. **Dim** sets the screen to 2% or 100%.
- **Receive** announces a leader. **Send** connects, sends 44,737 bytes (as large as 500 tokens) and checks the answer.

The contents are not encrypted or signed, and nothing is saved.

## Results

31 December 2026, a Galaxy S9 (Android 10) and an iPhone XR (iOS 18), both apps open on the screen:

| Bluetooth | Went well | Connecting | Sending | In total |
|---|---|---|---|---|
| iPhone sends to S9 | 3 of 3 | 1.3 s | 5.6 to 5.8 s | 7.8 to 8.0 s |
| S9 sends to iPhone | 4 of 4 | 1.2 to 1.9 s | 9.2 to 9.8 s | 12.3 to 13.1 s |

Both used packets of 500 bytes.

**Join code:** both phones scan the largest code (65 modules) from the other's screen, in the light and in the dark, as the tester reported.
The S9's log has three good scans, the first 1.5 seconds after opening the camera. The codes were 2 to 19 seconds old by the S9's clock, so
the clocks agree well enough. The iPhone's times were not kept.

Once the S9 also read something that isn't a game code, and refused it; a good scan followed 0.1 seconds later. The cause is not known. The
trial app reads every kind of barcode, so the real app should look for QR codes only.

## Android's own screen to choose the leader

Google asks this of apps with children among their players: Android looks for the leader and the player confirms, and the app doesn't look
for devices itself (Companion Device Manager). Only the Android trial app has it: **Choose + send** asks yes or no for the first leader that
fits, **From a list** shows all, and **Send again** uses the earlier choice.

31 December 2026, the S9 (Android 10) sends to the iPhone XR, **without the location permission**:

| Test | Result |
|---|---|
| Android's screen | Comes after 0.15 to 0.5 s and says "CTF team 01". The player presses OK |
| Send after choosing | 3 of 3 went well. Connecting 1.9 s and sending 9.3 to 9.8 s, as without the screen (1 run: 1.9 and 9.5 s) |
| Send again without the screen | 2 of 2, also after the app had Android forget the leader |
| The leader's app was closed and opened | Send again went well |
| Send again after 18 minutes | **Fails**: 9 attempts in 60 s got no connection. The iPhone had another address by then. Choosing it again worked at once |
| Filter on the service ID, the way the documentation suggests | **Never matches on Android 10**, although the phone receives the leader several times a second |
| Filter on the raw bytes of the announcement | Works. An iPhone announces 3 bytes more before the ID than an Android phone, so it takes two filters |
| No leader near | Android stops after 20 s and **doesn't tell the app**. The app needs its own time limit |

So a choice is good for a few minutes, and not for a whole game: the player confirms at each hand-in. Android remembers every choice, also
after the address has changed. The app should have it forget them (`forget` in `Chooser.java`).

Not tested with this screen: Android 12 and newer, an Android phone as leader (its filter is calculated, not tried), more than one leader
in the list, and location switched off on the phone, which Android's documentation says must be on.

**Not tested yet:** several senders at once, a greater distance, two phones of the same kind, and going on
after a lost connection.
