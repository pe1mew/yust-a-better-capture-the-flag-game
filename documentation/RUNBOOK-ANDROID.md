# Android runbook

How the project's Android apps get onto a phone today, and what must happen before one can be in Google Play. The iPhone counterpart is
[RUNBOOK-IOS.md](RUNBOOK-IOS.md).

**Status, 31 December 2026:** a prototype. There is no release, no store entry and no planned date. Part 1 is for now; part 2 is
preparation. The configuration was read from the files. The commands were not run while writing this. Store rules were read on the
pages under [Sources](#sources); they change, so read them again before acting.

## Principles

- **What can't be undone is decided here first**, under [To decide](#to-decide), and only then typed into Play Console.
- **Keys never enter the repository**: no keystore, password or `keystore.properties`. The repository is public.
- **Hand in before you remove.** Removing an app, or clearing its data, deletes the tokens on that phone.
- **The players are children.** A new permission, network connection or library needs a look at privacy first.
- **The listing describes the app that exists.** Say that something works on a phone only if the
  [demo README](../prototype/demo/README.md) or the [trial README](../prototype/demo/next/trial/README.md) says so.

# Part 1: today

## The apps

All have Android 8.0 (API 26) as minimum and target Android 16 (API 36). They install next to each other.

| App | Name on the phone | Folder | Application ID | What it is |
|---|---|---|---|---|
| Demo | CTF demo | `prototype/demo/android` | `nl.pe1mew.ctfdemo` | Works with real cards and the Master on a computer, for two teams |
| GUI | nfCTF | `prototype/gui/android` | `nl.pe1mew.ctfgui` | Shows the design; everything from outside is pretended |
| Trial | CTF trial | `prototype/demo/next/trial/android` | `nl.pe1mew.ctftrial` | Tries the join code and Bluetooth of the next version; no cards |
| Next | CTF hunter and CTF leader | `prototype/demo/next/android` | `nl.pe1mew.ctfnext` | Next version, one app with two icons. The hunter joins, takes tokens and hands them in to the leader. The leader joins, shows the code, adds cards, loads tokens and receives from hunters. Handing in to the Game Master isn't built |

None of these is the app for the stores. That one has to be made from the GUI and the next version.

## Set up the computer

1. Install a JDK, 17 or newer, and the Android SDK with platform 36.
2. Set `JAVA_HOME` to the folder of the JDK and `ANDROID_HOME` to the folder of the SDK.
3. Put `adb` on the path: it is in `platform-tools` in the SDK folder.

Each project has its own Gradle wrapper. The first build needs internet, to download Gradle and the libraries. The game doesn't.

## Set up the phone

1. Switch on *Developer options*, and in it *USB debugging*.
2. Connect the phone with USB and accept the computer on the phone.
3. Switch on NFC, and Bluetooth for the demo and the trial.

Check that the phone is listed as `device`, not `unauthorized`:

```bash
adb devices
```

With more than one phone connected, add `-s <serial number>` after `adb`, and set `ANDROID_SERIAL` for Gradle.

## Build and install

Run these from the root of the repository. Each builds a debug version and installs it over the old one; the data stays.

Demo:

```bash
(cd prototype/demo/android && ./gradlew installDebug)
```

GUI:

```bash
(cd prototype/gui/android && ./gradlew installDebug)
```

Trial:

```bash
(cd prototype/demo/next/trial/android && ./gradlew installDebug)
```

Next version, hunter and leader:

```bash
(cd prototype/demo/next/android && ./gradlew installDebug)
```

To build without a phone, use `assembleDebug`. The file is then `app/build/outputs/apk/debug/app-debug.apk` in the project's folder.

## Start

Tap the icon, or start from the computer.

Demo:

```bash
adb shell am start -n nl.pe1mew.ctfdemo/.MainActivity
```

GUI:

```bash
adb shell am start -n nl.pe1mew.ctfgui/.MainActivity
```

Trial. The mode is optional: `receive`, `send`, `show` or `scan`:

```bash
adb shell am start -n nl.pe1mew.ctftrial/.TrialActivity --es mode receive
```

Hunter:

```bash
adb shell am start -n nl.pe1mew.ctfnext/.HunterActivity
```

Leader:

```bash
adb shell am start -n nl.pe1mew.ctfnext/.LeaderActivity
```

What to do next:

- **Demo:** it needs the Master and a card reader. Follow the [demo steps](../prototype/demo/README.md#demo-steps).
- **GUI:** use the dashed **SIM** button for everything from outside. See the [GUI README](../prototype/gui/README.md).
- **Trial:** it needs a second phone with the trial app, Android or [iPhone](RUNBOOK-IOS.md).
- **Hunter:** it needs a leader's code and prepared cards. **Hand in** goes over Bluetooth: a hunter to the phone
  with CTF leader open, and a receiver to the Game Master. **Ask the project owner before writing to a real card.**
- **Leader:** it needs `prototype/demo/next/mac_master.py` on a Mac with Bluetooth, and a card reader to prepare cards. Press **New game**,
  choose for each team whether it is hunted or hunters, and start the game. Then choose a team, scan the code on the Mac, and answer whether the
  kind is right. The Mac and all phones need the same version; otherwise the app says that the code is for another version. Joining, telling whether the team is hunted, and **Hand in to Game Master** go over Bluetooth. Before
  handing in, choose **Receive tokens** on the Mac. One phone can lead one team and hunt for another, in the two apps.
  **Ask the project owner before writing to a real card.**

## Read the logs

| App | Log tag |
|---|---|
| Demo | `ctfdemo` |
| Trial | `ctftrial` |
| Hunter and leader | `ctfnext` |
| GUI | None of its own |

Follow the apps' own lines:

```bash
adb logcat -s ctfdemo ctftrial ctfnext
```

Show crashes, of any app:

```bash
adb logcat -b crash
```

A whole log can hold data of other apps. Read it before you share it, and never put card UIDs in an issue or a commit.

## Remove

**First hand in the tokens.** Removing deletes the tokens, the key of the cards and, in the demo, the phone's own key. The apps switch off
backup, so nothing comes back. The phone has to join again, and in the demo that takes a new QR code.

Demo; for another app, use its application ID from the table above:

```bash
adb uninstall nl.pe1mew.ctfdemo
```

Removing an app doesn't restore cards. The Master does that, with its own keys: see **Restore card to factory** in the
[demo README](../prototype/demo/README.md#demo-steps).

## Common problems on a phone

| Symptom | Likely cause | What to do |
|---|---|---|
| `adb devices` shows nothing | USB debugging is off, or a cable that only charges | Switch it on, try another cable. Windows may need a USB driver |
| `unauthorized` | The computer isn't accepted yet | Unlock the phone and accept the question |
| `SDK location not found` | `ANDROID_HOME` isn't set | Set it, and open a new terminal |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | The app was built on another computer, with another debug key | Hand in, remove the app, install again |
| "NFC is off" | NFC is switched off | Switch it on in the phone's settings |
| "No NFC" in the demo, or "this phone doesn't have it" in the hunter's app | The phone has no NFC | Use another phone. The GUI app works without NFC |
| The first taps after scanning a QR do nothing, or open Android's own tag screen | The phone blocks NFC for a moment when the camera closes | Wait a second and tap again. The demo and hunter's app ask for NFC again after 1 second |
| "Card moved too early" | Contact was lost before anything was taken | Hold the card still until the phone vibrates |
| "Tap this card again!" | The token is only half taken | Hold the **same** card against the phone |
| "Your leader's phone is not found" while handing in | CTF leader isn't open on the leader's screen, Bluetooth is off, or it leads another team | The leader's screen must say "Hunters can hand in now". Nothing is lost; try again |
| "Your leader's phone can't read this" | The team has another leader now, and this phone still has the old code | Scan the code on the new leader's phone, and hand in again. Nothing is lost |
| "Hunters can't hand in to this phone: other apps keep Bluetooth busy" | The phone can't announce itself: Bluetooth error 2. Seen on a Huawei SNE-LX1 (Android 10), which has one place to announce from; probably Google Play services, which Quick Share is part of, held it | Let another phone lead. First hand in to the Game Master what this phone received. The Game Master then chooses **Replace leader**, and the hunters scan the new leader's code and hand in everything again. Or try: in Settings, Google, Quick Share (or Nearby Share), choose that nobody can see this phone, then open **CTF leader** again. With that the Huawei could announce itself the next day, and a hunter handed in to it, but it isn't proven that this helped: Google Play services had also restarted, and with another app, switching Quick Share off didn't help. Bluetooth off and on didn't help. Check this before a game |
| "The Game Master is not found" | While handing in: the Mac isn't on **Receive tokens**. Or its window isn't open, is on **Bluetooth off**, or says NOT READY | Choose the right one in the Mac's window, and try again. Nothing is lost |
| "Wrong card" | Not an NTAG424 DNA or NTAG213, 215 or 216 | Use a game card |
| Joining or handing in gets no answer | Bluetooth off, permission refused, too far away, or the Master isn't receiving | Check those four and try again; nothing is lost |
| No question about a permission any more | It was refused before | Phone settings, the app, *Permissions* |
| Trial on Android 11 or older asks for location | There, looking for Bluetooth devices needs it | Allow it for the trial. The app doesn't read a location |
| The code is "too old, or a clock is wrong" in the hunter's app | The clocks differ by more than 2 minutes, or it is an old code | Set both clocks to automatic, and scan the code on the screen |

Tested phones: the Galaxy S23 (Android 17) and S9 (Android 10) with the demo, the S9 with the trial app, and both
with the apps for hunters and leaders. A Huawei SNE-LX1 (Android 10) could lead a team, but not receive from hunters on 31 December 2026; the next day it could, and a hunter handed in 2 tokens to it. The READMEs say what was and wasn't tested on them, and for the last two the
[draft contract](../prototype/demo/next/CONTRACT.md).

# Part 2: the road to Google Play

## To decide

Nothing here is decided, unless it says so.

| Decision | Recommendation | Why | Can it be undone? |
|---|---|---|---|
| In a public store at all? | Settle this first. Look again at N11 of the first design | [N11](../design/archive/game1-v3.md) says to keep the app private, because the app would hold the card master key. In the demo and the next version a phone gets only the token file key, when it joins. The [draft](../prototype/demo/next/CONTRACT.md) accepts the remaining risk of a modified app (D1), but doesn't mention stores | Partly: an app can be taken down, copies stay |
| Application ID | A new one, without `demo`, `gui`, `trial` or `next`, the same as on iPhone if it is free | Those names are for test apps, which then stay installed next to it | **No. Permanent on Play, and never reusable** |
| Free or paid | Free, without ads or purchases | Fits a scouts' game, and avoids the ad rules for children | **Free can't become paid** |
| Account and developer name | An organisation, if one wants to own the game; otherwise a person | A personal account shows the person's legal name and country, and needs the closed test below. An organisation needs a D-U-N-S number | Developer name can change. Moving an app to another account: check this first |
| App signing key | A key of our own, if APKs are also shared outside Play; otherwise the one Google makes | With one key, copies from both places can update each other. Losing our own key can't be repaired | Before the first open test or production release. **After that hardly** |
| App name | Short, at most 30 characters, the same in both stores | **nfCTF**, decided on 31 December 2026. The demo and trial apps keep their test names | Yes |
| App or game, and category | Game, *Adventure* | That is what it is. A free game is also listed for PC by default, where it is useless: look for the way to switch that off | Yes; check this first |
| Age groups | Name the real ages of the players. Choose 13 and over only if younger scouts really don't use the app | Google checks the answer. Any group under 13 brings the Families policy, see below | Yes, with a new review |
| Countries | The Netherlands and Belgium first | The texts are Dutch and English, and support stays small | Yes; easier to add than to take away |
| Languages of the listing | Dutch and English | The app has both (G8) | Yes |
| Lowest Android version | Keep 8.0. The location permission is no longer a reason for 12, because Android looks for the leader | Going to Android 12 excludes older phones, such as the Galaxy S9 that is used for testing | Yes, but it drops users |
| Version numbers | `1.0.0` for people, and a number that only goes up for `versionCode` | Play refuses a `versionCode` that was used before | A used number is gone |
| How a reviewer can try it | A practice mode in the app, with pretended cards and players | A reviewer has no cards, leader or Game Master. The GUI app already works that way | Yes |
| Contact address | A project address, not a private one | It is shown in public | Yes |

## Without a store

| Way | Good for | Limits |
|---|---|---|
| `adb`, as in part 1 | Developers | Needs a computer. Google says `adb` stays free of developer verification |
| Sharing an APK | A known group of testers | Until the 2027 rollout of developer verification, as before. After it, the developer must be registered, or the user must go through an "advanced flow" with a day's wait |
| Limited distribution account | A small group | Up to 50 devices, no fee and no identity check. Players accept an invitation |
| Internal test on Play | A known group with Google accounts | Up to 100 testers, by e-mail address. Needs a Play account |

Developer verification started on 30 September 2026 in Brazil, Indonesia, Singapore and Thailand, for the named app stores. Google plans the
rest of the world in 2027. **Check this first** before sharing APKs in 2027.

Children's e-mail addresses don't belong on a test list. Use adult testers.

## What must be ready in the app

- [ ] The GUI, cards and Bluetooth in one app, in line with `GUI-DESIGN.md`, [section 13](../prototype/gui/GUI-DESIGN.md).
- [ ] The **SIM** button of the GUI app is out of the release, or turned into a clear practice mode.
- [ ] A release build that isn't debuggable. No project has a signing configuration yet.
- [ ] An icon. Only the GUI app has one; its licence is in [license.md](../license.md).
- [ ] The sentence that explains the camera and Bluetooth before the phone asks (section 8 of the GUI design), in Dutch and English.
- [ ] A link to the privacy policy in the app. Play asks for it there and in the listing, also when no data is collected.
- [ ] The licences of the font, the artwork and the libraries, in *About this app*.
- [ ] No keys, tokens or card UIDs in the log of a release.
- [ ] `targetSdk` at the level Play asks. It is 36 now, which is what new apps need since 31 August 2026. The level has gone up yearly.

## Permissions

| Permission | In | Needed for | For Play |
|---|---|---|---|
| `NFC`, with the feature required | Demo, hunter | Reading and changing cards | Play hides the app from phones without NFC. No form found |
| `CAMERA` | Demo, trial, hunter | Scanning the code. The images aren't kept | Explain it in the app and the policy. No form found |
| `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT` | Demo, trial | Joining and handing in, from Android 12 | Asked as *Nearby devices*. See Families below |
| `BLUETOOTH_SCAN` with `neverForLocation` | Trial | Finding the receiver, from Android 12 | The same. The flag states that no location is derived |
| `BLUETOOTH`, `BLUETOOTH_ADMIN`, up to Android 11 | Demo, trial | The same, on older phones | None found |
| `ACCESS_FINE_LOCATION`, up to Android 11 | Trial | Older phones need it to look for Bluetooth devices | Say in the listing that no location is read. See Families below |
| `VIBRATE` | Demo, GUI, hunter | Telling the player that a card is done | None |
| `INTERNET` | **None of the manifests** | Not needed: online help opens in the browser (G64) | Keep it out. It supports the privacy answers |

- The demo only announces itself, so it needs no location. In the
  [next protocol](../prototype/demo/next/PROTOCOL.md) a player's phone needs the leader,
  but Android looks for it (D7 of the [contract](../prototype/demo/next/CONTRACT.md)). On Android 10 that worked without location. Whether the
  real app can also do without `BLUETOOTH_SCAN` on Android 12 and newer: **check this first**.
- Libraries can add permissions. Before each release, look at the merged manifest, not only at our own.
- From target API 37, Play wants a declaration for `ACCESS_FINE_LOCATION`. Whether that also holds with
  `maxSdkVersion="30"`: **check this first**.

## The players are children

The app has no account, no ads, needs no internet and asks no name (G3, G4). That makes the answers short, but doesn't take the rules away.

If any age group under 13 is chosen, the **Families policy** applies. What matters most here:

| Rule | Consequence for this game |
|---|---|
| "Apps must use the Companion Device Manager (CDM) when requesting Bluetooth" | It holds as soon as children are **one** of the age groups. The only exception is for Android versions without CDM, and it exists from 8.0. **Tried on a Galaxy S9: the game can work with it**, see the [trial](../prototype/demo/next/trial/README.md). A player then confirms the leader on a screen of Android. CDM has nothing for the phone that announces itself, the leader: ask Google about that |
| An app **only** for children may not ask for location | Then the permission for Android 11 and older can't stay: raise the lowest version to 12, or use CDM. On the S9, CDM worked without the location permission |
| No advertising ID, MAC address, IMEI and the like may be sent | The game doesn't need them. Keep them out, also in libraries |
| Libraries must be suitable for children | Few libraries, and none for ads, statistics or crash reports |
| Social features need extra care | The game has no chat or free text. Keep it so |

Choosing 13 and over to avoid this only works if it is true. Google also looks at the listing: drawings that appeal to children can lead
to a refusal. The team animals may do that.

Privacy laws for children apply as well, such as the GDPR. Get advice on that before a release; this runbook isn't legal advice.

### Privacy policy

It must be a public web page, without a login, not a PDF, about this app. It doesn't exist yet. To describe, after checking the code:

- No account, name, ads, statistics or server of the developer.
- What stays on the phone: the scanned code with keys, the phone's own key, and tokens.
- What goes to a nearby phone of the game, over Bluetooth, and that this is encrypted.
- What anyone nearby can see. In the draft: the kind of phone, the team, the game and a number of tokens.
- What the camera, NFC, Bluetooth and, on older phones, location are for.
- That a card can show a web link, and online help opens a web page of the Game Master. Those pages have their own rules.
- How to delete everything: remove the app.

### Data safety form

Needed for closed, open and production releases, also when nothing is collected. An app that is only in internal testing is exempt.

| Data | Leaves the phone? | Google's rule | Proposed answer |
|---|---|---|---|
| Camera images, NFC | No | Data handled only on the phone isn't "collected" | Not collected |
| Tokens, pass, phone's public key | Yes, to the phone of the leader or Game Master, encrypted | Exempt if only sender and recipient can read it | Not collected |
| Bluetooth announcement | Yes, not encrypted | It has no name or phone number; it does show a role and team nearby | **Judge again with the final protocol** |
| Anything to the developer | No | | Not shared |

Expected result: no data collected or shared. Fill it in from the released code, not from this table, and keep the policy the same.

## Google Play, step by step

### Step 1: account

1. Decide person or organisation. The account owner must be at least 18. Registration costs US$25, once.
2. Verify identity, and for a new personal account also a real Android phone, with the Play Console app.
3. Look at what the public profile shows before publishing.

Whether the project has an account isn't recorded here. Don't add account details: this repository is public.

### Step 2: app record

Play Console, *Create app*. Fill in the decided values. **The application ID is permanent**, so compare it with `build.gradle.kts` first.

### Step 3: app content

| Task | Starting point |
|---|---|
| Privacy policy | The page described above |
| Ads | None |
| Sign-in details | No login. Explain step by step how to reach everything without cards or other players |
| Target audience | The decided age groups |
| Content rating | Answer from the finished app: hunting and capturing tokens, no violence, no purchases, no chat |
| Data safety | See above |
| Permissions | Only if Play asks after the upload |
| Others that Play shows | Read them then; the list changes |

### Step 4: signing

Play signs what players get with the **app signing key**. We sign the upload with the **upload key**. Use two different keys.

| Key | If lost |
|---|---|
| Upload key | Google can reset it |
| App signing key, kept by Google | Google keeps it |
| App signing key of our own | **No repair.** No more updates outside Play |

1. First add `*.jks`, `*.keystore` and `keystore.properties` to the `.gitignore` of the project. They are not in it yet.
2. Make the upload key **outside** the repository. RSA of at least 2048 bits is required. `keytool` asks for a password:

   ```bash
   keytool -genkeypair -keystore <folder outside the repository>/upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10950
   ```

3. Put the file and password in a password manager, and a copy somewhere offline.
4. Let the release build read them from a `keystore.properties` that git ignores, and stop with an error if it is missing.
5. Our own app signing key: set it in Play Console before the first open test or production release.

### Step 5: test tracks

| Track | Use | Rule |
|---|---|---|
| Internal | Every build first | Up to 100 testers |
| Closed | A field test with leaders and parents | See below |
| Open | Not needed | |
| Production | After everything above | |

A personal account made after 13 November 2023 needs a closed test with **at least 12 testers, opted in for 14 days without a break**,
before it may ask for production. Google usually answers within 7 days. Find more than 12, so that one who stops doesn't end the count.
Testers need a Google account.

A useful field test needs cards, a Game Master and several phones, outdoors and in the dark.

### Step 6: listing

| Part | Requirement |
|---|---|
| Name | At most 30 characters |
| Short description | At most 80 characters |
| Full description | At most 4,000 characters. Say that cards and other players are needed, and why older phones ask for location |
| Icon | 512 × 512 PNG, at most 1,024 kB |
| Feature graphic | 1,024 × 500, JPEG or PNG without transparency |
| Phone screenshots | 2 to 8, each side 320 to 3,840 pixels, long side at most 2.3 times the short side |
| Contact | An e-mail address, verified and public |

Use real screens of the app, without a readable join code: that code holds keys. No photos of recognisable children.

### Step 7: each release

These steps start when the app for the store exists.

1. Raise `versionCode` and `versionName`, and update [changelog.md](../changelog.md).
2. Run all tests in [CLAUDE.md](../CLAUDE.md), under *How to Work Here*.
3. Try the whole chain on real phones and cards: join, take, pull a card away early, hand in, count, restore.
4. Go through permissions, data safety and the privacy policy again.
5. Build the bundle in the folder of that app. New apps on Play must be a bundle, not an APK:

   ```bash
   ./gradlew bundleRelease
   ```

   The file is `app/build/outputs/bundle/release/app-release.aab`. Without a signing configuration it isn't signed for upload.
6. Upload to the internal test, install from Play on two phones, and repeat step 3.
7. Promote the same bundle to the closed test, and later to production. An update can go to a part of the users first.
8. Tag the commit that was released.

Never bring out a new version during a game weekend. Phones with different formats can refuse each other.

### After a release

- [ ] Install from the Play link on a phone that never had a test version.
- [ ] Play with flight mode on, then NFC and Bluetooth on: everything works without internet.
- [ ] The permissions that Android shows are the ones in the table.
- [ ] A phone with the previous version updates and keeps its tokens.
- [ ] An Android phone and an iPhone work together, if both are released.
- [ ] The listing, policy and data safety are what we wrote, in both languages.
- [ ] Crashes in Play Console, for at least a week.

## Common problems with Play

| Symptom | Likely cause | What to do |
|---|---|---|
| Version code already used | It was uploaded before, on any track | Raise it |
| Target API too low | The yearly requirement went up | Raise `targetSdk`, read what changes, and test again |
| Wrong signing key | Not signed with the registered upload key | Use that key, or ask for a reset |
| Production stays closed | Fewer than 12 testers, or not 14 days in a row | Find more testers and keep the test running |
| Refused for the audience | The listing or drawings appeal to children, the age groups say otherwise | Correct whichever is untrue |
| Reviewer can't use the app | No cards or second phone | Improve the instructions and the practice mode |
| Play version doesn't install over a test version | Another signing key | Hand in, remove the test version, install again |

## Keep this file true

| Change | Update |
|---|---|
| A decision is made | The table [To decide](#to-decide), with the date |
| An app, ID or permission changes | Part 1 and the permission table |
| Something was tested on a phone | The README of that app, then here |
| A strange problem was solved | [memory/gotcha-log.md](../memory/gotcha-log.md) |

## Sources

Read on 31 December 2026:

- Target API level: https://developer.android.com/google/play/requirements/target-sdk
- Closed test for new personal accounts: https://support.google.com/googleplay/android-developer/answer/14151465
- Test tracks: https://support.google.com/googleplay/android-developer/answer/9845334
- Families policy: https://support.google.com/googleplay/android-developer/answer/9893335
- Target audience: https://support.google.com/googleplay/android-developer/answer/9867159
- App content and privacy policy: https://support.google.com/googleplay/android-developer/answer/9859455
- Data safety: https://support.google.com/googleplay/android-developer/answer/10787469
- Location and other permissions: https://support.google.com/googleplay/android-developer/answer/16558241
- Bluetooth permissions: https://developer.android.com/develop/connectivity/bluetooth/bt-permissions
- Companion devices: https://developer.android.com/develop/connectivity/bluetooth/companion-device-pairing
- Signing: https://support.google.com/googleplay/android-developer/answer/9842756
- App bundles: https://developer.android.com/guide/app-bundle
- Create an app, name and descriptions: https://support.google.com/googleplay/android-developer/answer/9859152
- Free or paid: https://support.google.com/googleplay/android-developer/answer/6334373
- Graphics: https://support.google.com/googleplay/android-developer/answer/9866151
- Account, fee and age: https://support.google.com/googleplay/android-developer/answer/6112435
- What an account shows, person or organisation: https://support.google.com/googleplay/android-developer/answer/13628312
- Phone check for new accounts: https://support.google.com/googleplay/android-developer/answer/14316361
- Developer verification: https://developer.android.com/developer-verification/guides and
  https://developer.android.com/developer-verification/guides/faq

**Not checked, so check this first:**

- What the Companion Device Manager rule asks of a phone that only announces itself, as a leader does.
- Whether CDM works the same on Android 12 and newer.
- Whether the location declaration is needed for a permission that stops at Android 11.
- Moving an app to another account, changing between app and game, and switching off the listing for PC.
- Which privacy laws apply, and from which age a child may decide.
- The questions inside Play Console: they were not opened for this.
