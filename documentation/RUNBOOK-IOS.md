# iPhone runbook

How the project's iPhone apps get onto an iPhone today, and what must happen before one can be in TestFlight or the App Store. The Android
counterpart is [RUNBOOK-ANDROID.md](RUNBOOK-ANDROID.md).

**Status, 31 December 2026:** a prototype. There is no release, no store entry and no planned date. Part 1 is for now; part 2 is
preparation. The configuration was read from the files. The commands were not run while writing this. Apple's rules were read on the
pages under [Sources](#sources); they change, so read them again before acting.

## Principles

- **What can't be undone is decided here first**, under [To decide](#to-decide), and only then typed into App Store Connect.
- **Signing material never enters the repository**: no certificates, `.p12` or `.p8` files, provisioning profiles or team IDs. The team goes
  in `Local.xcconfig`, which git ignores. The repository is public.
- **Hand in before you remove.** Removing an app deletes the tokens on that phone.
- **The players are children.** A new permission, network connection or library needs a look at privacy first.
- **Both stores get the same answers**, where the apps do the same.
- **The listing describes the app that exists.** Say that something works on an iPhone only if the
  [demo README](../prototype/demo/README.md) or the [trial README](../prototype/demo/next/trial/README.md) says so.

# Part 1: today

## The apps

Both need iOS 16 or newer and are for iPhone only. They install next to each other.

| App | Name on the phone | Project | Scheme | Bundle ID | NFC |
|---|---|---|---|---|---|
| Demo | CTF demo | `prototype/demo/ios/CTFDemo.xcodeproj` | `CTFDemo` | `nl.pe1mew.ctfdemo` | Yes |
| Trial | CTF trial | `prototype/demo/next/trial/ios/CTFTrial.xcodeproj` | `CTFTrial` | `nl.pe1mew.ctftrial` | No |

- **Demo:** works with real cards and the Master on a computer, for two teams.
- **Trial:** tries the join code and Bluetooth of the next version, without cards.
- **There is no iPhone version of the GUI app or of the hunter's app.** The GUI design is accepted for now, so it can be made
  ([feedback list](../prototype/gui/FEEDBACK.md)).

None of these is the app for the store.

## Set up the computer

1. Use a Mac with Xcode 16 or newer.
2. Add your Apple Account in Xcode's settings.
3. For the demo, that account must be in the **paid** Apple Developer Program. Apple's table gives NFC Tag Reading to program members only,
   not to a free account.

## Signing

Both projects sign automatically and read the team from one file, which git ignores. The trial uses the file of the demo.

1. Make `prototype/demo/ios/Local.xcconfig` with one line, and your own team ID from your Apple developer account:

   ```
   DEVELOPMENT_TEAM = ABCDE12345
   ```

2. Check that git ignores it. This must print the path:

   ```bash
   git check-ignore prototype/demo/ios/Local.xcconfig
   ```

3. Don't choose a team in Xcode's *Signing & Capabilities*: that writes it into the project file, which is public.

What Xcode does with it, at the first build for an iPhone:

| Part | For the demo |
|---|---|
| App ID | Registers the bundle ID in your account, with the capability *NFC Tag Reading* |
| Provisioning profile | Makes one that names the App ID, your certificate, your iPhone and the NFC entitlement |
| Entitlement | Takes `TAG` from `CTFDemo.entitlements`. It must be in the profile too |

A bundle ID belongs to one team. If Xcode says that it isn't available, use an ID of your own for your build, and don't commit that.

## Set up the iPhone

1. Connect it, unlock it, and trust the computer.
2. Switch on *Developer Mode*: *Settings*, *Privacy & Security*. It appears after the iPhone was connected to Xcode. The iPhone restarts.
3. Switch on Bluetooth. The demo needs an iPhone with NFC.

## Build, install and start

### With Xcode

Demo:

```bash
open prototype/demo/ios/CTFDemo.xcodeproj
```

Trial:

```bash
open prototype/demo/next/trial/ios/CTFTrial.xcodeproj
```

Choose your iPhone at the top and press Run. The simulator can show the demo's screen, but it can't read cards.

### From the terminal

Run these from the root of the repository. They show the demo; for the trial, replace the path, scheme, app and bundle ID with those in the
table.

Find the name of the iPhone:

```bash
xcrun devicectl list devices
```

Build. `build/` is ignored by git:

```bash
xcodebuild -project prototype/demo/ios/CTFDemo.xcodeproj -scheme CTFDemo -destination 'generic/platform=iOS' \
  -derivedDataPath prototype/demo/ios/build -allowProvisioningUpdates build
```

Install:

```bash
xcrun devicectl device install app --device "<name>" prototype/demo/ios/build/Build/Products/Debug-iphoneos/CTFDemo.app
```

Start:

```bash
xcrun devicectl device process launch --device "<name>" nl.pe1mew.ctfdemo
```

`-allowProvisioningUpdates` lets Xcode change App IDs and profiles in your developer account.

What to do next:

- **Demo:** it needs the Master and a card reader. Follow the [demo steps](../prototype/demo/README.md#demo-steps).
- **Trial:** it needs a second phone with the trial app, iPhone or [Android](RUNBOOK-ANDROID.md).

## What is different with NFC

- **The app can't wait for a card.** The player presses a button, and iOS shows its own panel. One press reads one card.
- The panel closes after at most 60 seconds. After a failed tap it stays open for the same card.
- **For the game:** a hunter with an iPhone presses **Scan card** before every card (G7). Hunting mode with a dark screen helps less there,
  because the panel comes up each time ([GUI design](../prototype/gui/GUI-DESIGN.md), hunting mode).
- iOS doesn't report MIFARE Classic cards at all, so the app can't say that it is a wrong card.
- In the next protocol, an iPhone announces itself only with the app open and the screen on. A leader with an iPhone must keep it so.
- An iPhone can show the lost and found link without the app. Apple says that it doesn't while the camera or an NFC panel is in use.

## Read the logs

**Demo:** it writes to the system log.

1. Open *Console* on the Mac, choose the iPhone and start.
2. Search for the subsystem `nl.pe1mew.ctfdemo`. The categories are `cards` and `bluetooth`.
3. Choose *Include Info Messages* in the *Action* menu, or most lines stay hidden.

**Trial:** it prints lines that start with `ctftrial:`. They are in Xcode's console, or here:

```bash
xcrun devicectl device process launch --console --terminate-existing --device "<name>" nl.pe1mew.ctftrial
```

A whole log can hold data of other apps. Read it before you share it, and never put card UIDs in an issue or a commit.

## Remove

**First hand in the tokens.** They are in one file in the app, which is kept out of backups, so nothing comes back. The phone then has to
join again with a new QR code.

Remove the app on the iPhone, or from the Mac:

```bash
xcrun devicectl device uninstall app --device "<name>" nl.pe1mew.ctfdemo
```

Removing an app doesn't restore cards. The Master does that, with its own keys: see **Restore card to factory** in the
[demo README](../prototype/demo/README.md#demo-steps).

## Common problems on an iPhone

| Symptom | Likely cause | What to do |
|---|---|---|
| "Signing requires a development team" | `Local.xcconfig` is missing or in the wrong folder | Make it in `prototype/demo/ios`, also for the trial |
| Personal teams don't support NFC Tag Reading | The team is of a free account | Use the team of a paid membership |
| The profile doesn't include the NFC entitlement | The App ID has no *NFC Tag Reading*, or the profile is older than that | Switch the capability on for the App ID in the developer account, and build again |
| The bundle ID isn't available | It is registered to another team | Use your own ID for your build, and don't commit it |
| The iPhone isn't in the list | Locked, not trusted, or Developer Mode is off | Check those three. An Xcode older than the iPhone's iOS can be the cause too |
| "Untrusted Developer" | iOS doesn't trust the certificate yet | *Settings*, *General*, *VPN & Device Management*, choose the developer and trust. The iPhone may need internet for this |
| The app stops opening after some days | The profile has expired. With a free account that is after 7 days | Build and install again, without removing the app |
| The card button is grey | No NFC, or the phone is busy with the Master | Use an iPhone with NFC, or wait or press **Stop** |
| "No card was read" | The panel's time was over | Press again and hold the card at the top of the phone |
| Nothing happens with a card | A MIFARE Classic card | Use an NTAG424 DNA or NTAG213, 215 or 216 |
| Contact is lost halfway | The card moved | Hold the **same** card there until the panel says it is done |
| No question about the camera or Bluetooth any more | It was refused before | *Settings*, then the app |
| Joining or handing in gets no answer | Bluetooth off, too far away, or the Master isn't receiving | Check those and try again; nothing is lost |

Tested iPhone: an XR with iOS 18, with the demo and the trial. The READMEs say what was and wasn't tested on it.

# Part 2: the road to the App Store

## To decide

Nothing here is decided, unless it says so.

| Decision | Recommendation | Why | Can it be undone? |
|---|---|---|---|
| In a public store at all? | Settle this first. Look again at N11 of the first design | [N11](../design/archive/game1-v3.md) says to keep the app private, because the app would hold the card master key. In the demo and the next version a phone gets only the token file key, when it joins. The [draft](../prototype/demo/next/CONTRACT.md) accepts the remaining risk of a modified app (D1), but doesn't mention stores | Partly: an app can be taken down, copies stay |
| Bundle ID | A new one, without `demo` or `trial`, the same as on Android if it is free | Those names are for test apps, which then stay installed next to it | **Not after the first upload of a build** |
| Person or organisation | An organisation, if one wants to own the game | The store shows the seller: a person's **legal name**, or the organisation's name. An organisation needs a D-U-N-S number | Difficult; check this first |
| Kids category | No, at first | It asks for a parental gate before links, and the online help is a link. Its age bands end at 11, and scouts can be older | **Not after approval with *Made for Kids*** |
| App name | At most 30 characters, the same in both stores | **nfCTF**, decided on 31 December 2026. The demo and trial apps keep their test names | Yes, with a new version |
| SKU | Something neutral | Only we see it | **No** |
| Category | Games, *Adventure* | That is what it is. A parent's time limit for games then also counts for this app | Yes; check this first |
| Price | Free, without ads or purchases | Fits a scouts' game | Yes |
| Countries | The Netherlands and Belgium first | The texts are Dutch and English. France has its own rules for encryption | Yes |
| Languages | Dutch and English | The app will have both (G8) | The main language can change |
| Devices and lowest iOS | iPhone only, iOS 16, as the demo now | An iPad was never tried with this game | Yes, but raising iOS drops users |
| Version numbers | The same version as Android, with a build number that goes up | Players can compare them | A used build number is gone |
| How a reviewer can try it | A practice mode in the app, with pretended cards and players, plus a video | A reviewer has no cards, leader or Game Master | Yes |
| Trader in the EU | Judge it with the account owner | Traders get their address, phone number and e-mail shown in the store | Yes |
| Contact address | A project address, not a private one | It is used in public | Yes |

## Without a public store entry

| Way | Good for | Limits |
|---|---|---|
| Xcode, as in part 1 | Developers | Needs the Mac and a paid account for NFC |
| Ad hoc | A few known iPhones | Every iPhone is registered first; at most 100 per membership year |
| TestFlight, internal | People in our own App Store Connect | Up to 100 |
| TestFlight, external | A field test | Up to 10,000. Apple reviews the first build. **A build stops after 90 days** |
| Unlisted app | A finished app for a limited group | Only found with the link, but anyone with the link gets it. Goes through App Review; not for a test version |

An unlisted app fits a game for known groups, and fits N11 better than a public entry. Ask for it when the app is finished.

## What must be ready in the app

- [ ] An iPhone version of the GUI, with cards and Bluetooth of the next version. Neither exists yet.
- [ ] An app icon. The iPhone projects have none; the drawing for Android is described in [license.md](../license.md).
- [ ] Texts in Dutch and English, also the three questions for permission. They are only in English now.
- [ ] A link to the privacy policy in the app and in App Store Connect. Apple asks for both.
- [ ] A **privacy manifest**, `PrivacyInfo.xcprivacy`. The projects have none. Look up which "required reason" APIs the finished app uses:
      Apple refuses an upload that uses them without a reason.
- [ ] A practice mode, if that is decided.
- [ ] The licences of the font, artwork and libraries, in *About this app*.
- [ ] No keys, tokens or card UIDs in the log of a release.
- [ ] Built with the SDK Apple asks. Since 28 April 2026 that is iOS 26, so Xcode 26 or newer. The demo itself builds from Xcode 16.

## Permissions and capabilities

| What | Where it is now | Needed for | For the store |
|---|---|---|---|
| NFC Tag Reading, `TAG` | `CTFDemo.entitlements`, and the App ID | Reading and changing cards | The profile for the store must have it too |
| `NFCReaderUsageDescription` | Demo | The reason for NFC | Required, may not be empty |
| Identifier `D2760000850101` in `Info.plist` | Demo | Finding an NTAG424 DNA | Leave it in, or that card arrives as another type |
| `NSCameraUsageDescription` | Demo, trial | Scanning the code | Say clearly what it is for |
| `NSBluetoothAlwaysUsageDescription` | Demo, trial | Joining and handing in | The same |
| Location | Not used | | Keep it out. The permission for older Android phones has no counterpart in these apps |
| Working in the background | Not used | | Keep it out: the design keeps the app open |

## The players are children

The app has no account, no ads, needs no internet and asks no name (G3, G4). That makes the answers short, but doesn't take the rules away.

| Subject | Apple's rule | Consequence for this game |
|---|---|---|
| Kids category | Age bands 5 and under, 6–8 and 9–11. No links out, purchases or distractions, except behind a parental gate. No information about the person or phone to others | Online help (G64) then needs a gate. The choice stays for all later versions |
| Words in the listing | "For Kids" and "For Children" are only for the Kids category | Don't use them outside it |
| Apps mainly for children | No statistics or ads of others, also outside the category | Keep them out |
| Privacy policy | Every app needs one | See below |
| Age rating | Follows from a list of questions | Answer from the finished app. Don't promise a rating before that |

Privacy laws for children apply as well, such as the GDPR. Get advice on that before a release; this runbook isn't legal advice.

### Privacy policy

Use one page for both stores. It doesn't exist yet. What it must say is in the
[Android runbook](RUNBOOK-ANDROID.md#privacy-policy). Apple also wants to read how long data is kept and how it is deleted.

### Privacy labels

Apple's "collect" means sending data off the phone in such a way that we or our partners can read it for longer than the moment needs.

| Data | Leaves the phone? | Proposed answer |
|---|---|---|
| Camera images, NFC | No | Not collected |
| Tokens, pass, phone's public key | Yes, to the phone of the leader or Game Master, encrypted | Not collected: neither we nor a partner can get at it |
| Bluetooth announcement | Yes, not encrypted, to anyone nearby | **Judge again with the final protocol** |
| Anything to the developer | No | Not collected |

Expected result: no data collected. Fill it in from the released code, and keep it the same as Google's data safety form.

### Encryption

App Store Connect asks about encryption, because an upload counts as export from the United States.

| Fact, from the demo's code | |
|---|---|
| What for | Reading cards; encrypting and signing messages between phones; checking tokens |
| Which | AES, ECDH and ECDSA on P-256, HKDF and SHA-256: published standards |
| From where | Apple's CryptoKit and CommonCrypto. The app builds AES-CMAC itself on top of Apple's AES, because iOS has none |

Apple's table asks for no documents if the encryption is limited to that in its operating system. With a standard algorithm from elsewhere,
it asks for a French declaration if the app is offered in France. So **stay with Apple's own encryption**.

Answer the questions with the finished app. Only then set `ITSAppUsesNonExemptEncryption`. Whether our own AES-CMAC changes the answer, and
whether a yearly report to the United States is due: **check this first**. The account owner is responsible for the answer.

## App Store, step by step

### Step 1: account

1. Decide person or organisation, and enrol in the Apple Developer Program: US$99 a year, or the local price. Some non-profit organisations
   can ask for an exemption.
2. Accept the current agreements in the account; Apple changes them.
3. If the membership ends, updates and TestFlight stop. Record who pays, outside this repository.

Don't add account details here: this repository is public.

### Step 2: App ID and app record

1. Register the decided bundle ID as an explicit App ID, with *NFC Tag Reading*.
2. App Store Connect, *Apps*, *New App*: name, main language, bundle ID, SKU and who has access.
3. Compare the bundle ID with the project. **It is fixed after the first uploaded build.** Removing the app doesn't free the ID.

### Step 3: signing for the store

A build for the store needs a distribution certificate and a store profile. With automatic signing, Xcode arranges both when you distribute.

- The private key is in the keychain of that Mac, or with Apple if Xcode uses cloud signing. Don't export it into the repository.
- Add `*.p12`, `*.p8` and `*.mobileprovision` to `.gitignore` before making such files. They are not in it yet.
- Players keep their app if a certificate is replaced. This is different from Android's app signing key.

### Step 4: forms

| Form | Starting point |
|---|---|
| Privacy labels and policy | See above |
| Age rating | Hunting and capturing tokens, no violence, no purchases, no chat, no open web in the app |
| Encryption | See above, for every new build unless `Info.plist` has the answer |
| Content rights | Our own artwork, and a font with an open licence: [license.md](../license.md) |
| Trader status | The decided answer |
| Review notes | See step 7 |

### Step 5: TestFlight

1. Raise the build number. In Xcode, choose *Any iOS Device*, then *Product*, *Archive*.
2. *Distribute App*, *App Store Connect*. Answer the encryption questions.
3. Internal testers first. Repeat the whole chain with cards.
4. Then an external group. Apple reviews the first build.

Testers need an Apple Account, the TestFlight app, and internet to install. Install **before** going to the field, and look at the 90 days:
a build must not end during a game. Ask adults to test, and don't collect children's e-mail addresses.

### Step 6: listing

| Part | Requirement |
|---|---|
| Name and subtitle | At most 30 characters each |
| Promotional text | At most 170 characters |
| Description | At most 4,000 characters. Say that cards, an iPhone with NFC and other players are needed |
| Keywords | At most 100 bytes |
| Screenshots | 1 to 10 per size. At least one for *iPhone with Dynamic Island (medium display)*: 1179 × 2556 or 1206 × 2622 |
| Support URL and copyright | A public page with a way to reach us |

Use real screens of the app, without a readable join code: that code holds keys. No photos of recognisable children. The iPhone XR has
another screen size, so its screenshots don't fit as they are. From April 2027 Apple also asks for iPhone Duo sizes for apps built with the
iOS 27.1 SDK.

### Step 7: review

Apple wants full access to the app, with the hardware or codes that are needed. Prepare:

- What the game is, that there is no account, and that it works without internet.
- Step by step: how to see every role in the practice mode.
- A video with real cards and two phones, without children in it.
- That iOS shows the NFC panel, and which cards are used.
- An offer to send cards.

A join code in the notes is no use: it is refused when the clocks differ by more than 2 minutes (J5).

### Step 8: each release

These steps start when the app for the store exists.

1. Raise the version (`MARKETING_VERSION`) and build number (`CURRENT_PROJECT_VERSION`), and update [changelog.md](../changelog.md).
2. Run all tests in [CLAUDE.md](../CLAUDE.md), under *How to Work Here*, also those with `swift`.
3. Try the whole chain on a real iPhone and real cards: join, take, pull a card away early, hand in, count, restore.
4. Go through permissions, privacy labels, privacy manifest and policy again.
5. Archive, upload, and test that build through TestFlight.
6. Choose the build in App Store Connect, and *Add for Review*, then *Submit for Review*.
7. Choose to release by hand, so that an approval doesn't bring out a version during a game weekend.
8. Tag the commit that was released.

Bring out Android and iPhone close together when a format changes. Phones with different formats can refuse each other.

### After a release

- [ ] Install from the store on an iPhone that never had a test version.
- [ ] Take a token from an NTAG424 DNA and from an NTAG21x tag: that proves the NFC entitlement in the store build.
- [ ] Play with flight mode on, then Bluetooth on. Check that NFC works then; it was not tried.
- [ ] iOS asks only for the camera and Bluetooth, in the right language.
- [ ] A phone with the previous version updates and keeps its tokens.
- [ ] An iPhone and an Android phone work together.
- [ ] The listing, policy and privacy labels are what we wrote, in both languages.
- [ ] Crashes in App Store Connect, for at least a week.

## Common problems with App Store Connect

| Symptom | Likely cause | What to do |
|---|---|---|
| Upload refused: SDK too old | Xcode is older than Apple asks | Update Xcode and test again |
| Upload refused: build already used | The same version and build number | Raise the build number |
| Upload refused: icon missing | The projects have no icon yet | Add one |
| Mail about a required reason API | The privacy manifest is missing or incomplete | Add the API and the true reason |
| *Missing Compliance* | The encryption questions are open | Answer them with the build |
| NFC works from Xcode, not from TestFlight | The entitlement isn't in the store profile | Check the App ID, and archive again |
| Refused: the reviewer can't use it | No cards or second phone | Improve the notes, video and practice mode |
| The TestFlight app stops opening | The build is 90 days old | Upload a new one in time |

## Keep this file true

| Change | Update |
|---|---|
| A decision is made | The table [To decide](#to-decide), with the date |
| An app, bundle ID, permission or capability changes | Part 1 and the permission table |
| Something was tested on an iPhone | The README of that app, then here |
| A strange problem was solved | [memory/gotcha-log.md](../memory/gotcha-log.md) |

## Sources

Read on 31 December 2026:

- Which membership has NFC: https://developer.apple.com/help/account/reference/supported-capabilities-ios
- Free and paid accounts: https://developer.apple.com/support/compare-memberships/
- Enrolment, price and seller name: https://developer.apple.com/programs/enroll/
- Developer Mode: https://developer.apple.com/documentation/xcode/enabling-developer-mode-on-a-device
- Trusting a developer (written for company apps): https://support.apple.com/en-us/118254
- NFC sessions: https://developer.apple.com/documentation/corenfc/nfctagreadersession
- Reading without an app: https://developer.apple.com/documentation/corenfc/adding-support-for-background-tag-reading
- App Review Guidelines (1.3, 2.1, 2.3.8, 5.1): https://developer.apple.com/app-store/review/guidelines/
- Kids category: https://developer.apple.com/kids/ and
  https://developer.apple.com/help/app-store-connect/manage-app-information/set-an-app-age-rating
- Categories: https://developer.apple.com/app-store/categories/
- Privacy labels: https://developer.apple.com/app-store/app-privacy-details/
- Privacy manifest: https://developer.apple.com/documentation/bundleresources/privacy-manifest-files and
  https://developer.apple.com/documentation/bundleresources/describing-use-of-required-reason-api
- Encryption: https://developer.apple.com/documentation/security/complying-with-encryption-export-regulations and
  https://developer.apple.com/help/app-store-connect/reference/app-information/export-compliance-documentation-for-encryption
- SDK and lowest iOS for uploads: https://developer.apple.com/news/upcoming-requirements/
- Name, bundle ID and SKU: https://developer.apple.com/help/app-store-connect/reference/app-information/app-information
- Texts of a version: https://developer.apple.com/help/app-store-connect/reference/app-information/platform-version-information
- Removing an app: https://developer.apple.com/help/app-store-connect/create-an-app-record/remove-an-app/
- Screenshots: https://developer.apple.com/help/app-store-connect/reference/app-information/screenshot-specifications/
- TestFlight: https://developer.apple.com/help/app-store-connect/test-a-beta-version/testflight-overview/
- Ad hoc and number of devices: https://developer.apple.com/help/account/devices/devices-overview/
- Unlisted apps: https://developer.apple.com/support/unlisted-app-distribution/
- Traders in the EU:
  https://developer.apple.com/help/app-store-connect/manage-compliance-information/manage-european-union-digital-services-act-trader-requirements

The 60 seconds of the NFC panel and the behaviour with cards are from the [demo README](../prototype/demo/README.md).

**Not checked, so check this first:**

- Whether our own AES-CMAC, on top of Apple's AES, changes the answers about encryption, and whether a yearly report is due.
- Which age rating comes out, and whether Apple accepts a practice mode and video instead of cards.
- Moving an app or account from a person to an organisation, and changing the category later.
- Which privacy laws apply, and from which age a child may decide.
- The menus and questions inside Xcode's distribution and App Store Connect: they were not opened for this.
