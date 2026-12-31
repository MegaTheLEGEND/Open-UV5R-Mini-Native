# Open UV-5R Mini, native apps

The web interface of [Open UV-5R Mini](https://github.com/MegaTheLEGEND/Open-UV5R-Mini) as an app for Windows, macOS,
Linux, Android and iPhone. It works offline and keeps the radio's Bluetooth link while you use other apps.

There is no separate front end here. Each app carries a copy of the published web site, serves it from the device
itself, and downloads a newer copy when the site changes (used from the next start).

## Download

From [Releases](../../releases/latest):

| System | File | Updates itself |
| --- | --- | --- |
| Windows | `UV-5R-Mini-Setup-*.exe` | yes |
| Windows, without installing | `UV-5R-Mini-*-portable.exe` | no (the web pages still do) |
| macOS | `*-arm64.dmg` (Apple chips) or `*-x64.dmg` (Intel) | no (the web pages still do) |
| Linux | `*.AppImage` or `*.deb` | yes |
| Android 8 or newer (64-bit or 32-bit) | `*.apk` | yes, unless the name ends in `-test` |

For iPhone there is `*-unsigned.ipa`; see [iPhone](#iphone).

## What to know

- Closing the window on a computer keeps the app, and the link, running in the tray. Quit from the tray.
- On Android a notification is shown while connected. Its Quit button closes the app.
- The USB cable (flashing, programming) works in the Windows and Linux apps, not on Android.
- The macOS app is not signed by Apple. The first time, open it from System Settings, Privacy & Security, with
  "Open Anyway". It has not been tried on a Mac.
- On Linux, Web Bluetooth is an experimental part of the engine.
- Flashing needs your own stock file, as on the web page.

## How releases are made

A release is made:

- by hand: Actions, Build, Run workflow (or `gh workflow run Build`);
- by itself, within an hour or so of a new firmware release in the main repository.

A push here only runs the tests, and changes to the web pages make no release: installed apps fetch new pages by
themselves. A new download carries the pages as they were when it was built, until its first sync.

## Build

Node 24. For Android also JDK 21, the Android SDK (platform 36) and Gradle 9.8.

    node fetch-site.mjs                    # the published site into site/
    cd desktop && npm ci && npm start      # or: npm run dist
    cd android && gradle assembleDebug     # -Pabi=x86_64 for an emulator

## iPhone

The release has an unsigned IPA. iOS will not install it as it is: a tool such as Sideloadly or AltStore signs it with
your own Apple ID and installs it. With a free Apple ID it stops opening after 7 days until it is signed again. The
pages in the app update themselves; a new version of the app is installed the same way.

To build it yourself:

`ios/` is a Swift app: WKWebView, a CoreBluetooth bridge for the page's Web Bluetooth calls, and the same local
server and site updates as the other apps. It needs a Mac with Xcode 16 or newer and an iPhone with iOS 16 or newer.

1. `node fetch-site.mjs`
2. Put your team (and, if you like, your own bundle ID) in `ios/Local.xcconfig`, see `ios/Signing.xcconfig`.
3. Open `ios/UV5RMini.xcodeproj`, choose your iPhone and press Run.

Bluetooth only: iOS has no Web Serial, so nothing that needs the cable works. Listening also works with the screen locked.
The release workflow builds the IPA without signing it.

## Licence

[LICENSE.md](LICENSE.md), the same as the main repository. Used unchanged: Electron and electron-updater (MIT),
GeckoView, Firefox's engine (MPL-2.0). The web site each app carries includes third-party parts with their own
licences (the compiler, JieLi's libraries, MM9PDY's patch): see
[THIRD-PARTY.md](https://github.com/MegaTheLEGEND/Open-UV5R-Mini/blob/main/docs/THIRD-PARTY.md).
