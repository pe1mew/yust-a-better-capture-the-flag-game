# The app's user interface

| File | What it is |
|---|---|
| [GUI-DESIGN.md](GUI-DESIGN.md) | The design: what people see and do |
| [GUI-NOTES.md](GUI-NOTES.md) | The first notes, superseded by the design |
| `android/` | The behavioural app: looks and behaves like the design, with nothing real behind it |

## The behavioural app

It is called **nfCTF** on the phone, the name of the app to come, and installs next to the demo app. It has no permission for NFC, Bluetooth or the camera.
Everything from outside is pretended with the dashed **SIM** button, which is not part of the design. It can be dragged out
of the way.

```bash
cd prototype/gui/android && ./gradlew installDebug
```

This needs `JAVA_HOME` and `ANDROID_HOME`, as for the [demo](../demo/README.md).

| Folder | Contents |
|---|---|
| `engine/` | The behaviour, without Android: what is allowed when, and what happens |
| `engine/Ports.java` | What comes from outside: cards, codes, other phones, the clock and storage |
| `sim/` | The pretended outside world. The real functions of the demo take this place later |
| The rest | The screens, colours and swiping |

`tests/EngineTest.java` checks the behaviour against the numbered rules of the design:

```bash
cd prototype/gui/android && javac -d /tmp/engine app/src/main/java/nl/pe1mew/ctfgui/engine/*.java tests/EngineTest.java && java -cp /tmp/engine EngineTest
```
