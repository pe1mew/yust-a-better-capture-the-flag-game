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

**Not tested yet:** several senders at once, a greater distance, two phones of the same kind, and going on
after a lost connection.
