# Neutronbird

<img src="./images/thunderbird/ic_app_logo.svg" alt="Neutronbird logo" height="96" align="right">

Neutronbird is an Android mail app that talks to [Proton Mail](https://proton.me/mail) directly, without Proton Bridge.
It is a fork of [Thunderbird for Android](https://github.com/thunderbird/thunderbird-android) with a native Proton
backend added, so the same app can also keep your IMAP accounts.

> **Unofficial.** Neutronbird is not made, endorsed or supported by Proton AG or the Thunderbird project.
> It identifies itself to Proton's API as a Bridge client (`linux-bridge@3.27.2+pmclient`), because Proton rejects
> unknown clients. That may go against Proton's terms of service, and Proton can block it at any time. Use it at your
> own risk, and keep another way into your mailbox.

## Status

Early release. It works for reading and organising mail. It does not send mail yet.

|                         Works                         |                          Does not work yet                          |
|-------------------------------------------------------|---------------------------------------------------------------------|
| Sign in with a Proton address and password            | Sending and replying (the send button fails with a permanent error) |
| Two-factor sign-in with an authenticator code (TOTP)  | Accounts that only use a FIDO2 security key for 2FA                 |
| Human verification (CAPTCHA), solved in your browser  | Push notifications (mail arrives when the app syncs)                |
| Folders and labels, message download and decryption   | Server-side search, saving drafts, copying messages                 |
| Read and star flags, move, delete, mark all as read   | Phones with 32-bit ARM CPUs (the app ships arm64 and x86_64 only)   |
| Session stored encrypted with an Android Keystore key |                                                                     |

Everything else (IMAP and POP3 accounts, the message list, themes, settings) is inherited from Thunderbird for Android.

## Download

Get the APK from the [releases page](https://github.com/polymatheiia/neutronbird/releases/latest) and check it before
installing:

```sh
sha256sum -c neutronbird-*.apk.sha256
```

The APK is signed with its own key. The SHA-256 fingerprint of the signing certificate is in the release notes. Check it
with `apksigner verify --print-certs neutronbird-*.apk`.

- Application ID: `net.pmclient.neutronbird`. It installs next to Thunderbird and does not replace it.
- Android 7.0 (API 24) or newer.
- Gmail and Outlook sign-in through OAuth is not set up for this app ID. Use an app password with IMAP, or another
  provider.

## How it works

```
Neutronbird (Kotlin, this repo)
  backend/proton            Backend implementation, session storage, login and verification flow
  feature/autodiscovery/proton   Recognises Proton addresses during account setup
        │
        ▼  gomobile
pmengine.aar (Go)           github.com/polymatheiia/neutronbird-engine
        │
        ▼
Proton API  (go-proton-api, gopenpgp, parts of Proton Bridge for message decryption)
```

The engine does the Proton-specific work: SRP login, unlocking keys, fetching and decrypting messages into MIME. The
Kotlin side maps that onto Thunderbird's backend API, so the rest of the app does not need to know about Proton.

The password is used for sign-in only and is not stored. The app keeps a Proton session, encrypted with a key held in the
Android Keystore.

## Building

You need JDK 21, the Android SDK, the Android NDK, Go and `gomobile`.

1. Clone both repositories side by side:

   ```sh
   git clone https://github.com/polymatheiia/neutronbird.git
   git clone https://github.com/polymatheiia/neutronbird-engine.git
   ```
2. To build the engine yourself (step 3), check out the pinned Proton sources it builds against (commits are listed in the engine's `NOTES.md`):
   `refs/go-proton-api` and `refs/proton-bridge`.
3. Build the Go engine into the app. This step is optional: without it, Gradle downloads the pinned `pmengine.aar` from the
   engine repository and checks its SHA-256.

   ```sh
   FORK=$PWD/neutronbird neutronbird-engine/engine/build-aar.sh
   ```
4. Build the app:

   ```sh
   cd neutronbird
   ./gradlew :app-thunderbird:assembleFossDebug     # debug build
   ./gradlew :app-thunderbird:assembleFossRelease   # needs a signing config, see below
   ```

For a signed release, put a `tb.release.upload.properties` file in `.signing/` with `tb.release.storeFile`,
`tb.release.storePassword`, `tb.release.keyAlias` and `tb.release.keyPassword`. The folder is not tracked by git.

When you change the engine, upload the new AAR as a release asset of the engine repository and update the URL and SHA-256
in `fetchPmengine` in `app-thunderbird/build.gradle.kts`.

Before sending a change, run `./gradlew test lint detekt spotlessCheck`.

## Staying current with Thunderbird

Upstream is added as a `upstream` remote. Changes are merged on a branch (for example `merge-upstream-YYYY-MM-DD`), and
changes to shared Thunderbird files are kept small so that merges stay easy.

## License

The Thunderbird for Android code is licensed under the [Apache License, Version 2.0](LICENSE).

The Go engine uses code from [Proton Bridge](https://github.com/ProtonMail/proton-bridge), which is GPL-3.0. Because the
engine is linked into the app, **the Neutronbird APK as a whole is distributed under the GNU General Public License,
version 3**. The engine's license is in the engine repository (`engine/LICENSE`), and the source for both parts is
public. See [NOTICE](NOTICE) for third-party notices.

Thunderbird is a trademark of the Mozilla Foundation. Proton and Proton Mail are trademarks of Proton AG. They are used
here only to describe compatibility.
