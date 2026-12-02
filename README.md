<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="VoiPhone logo" width="128" />
</p>

<h1 align="center">VoiPhone</h1>

<p align="center"><b>Premium modern SIP / VoIP calling, made simple.</b></p>

<p align="center">
  <img src="https://img.shields.io/badge/version-1.1.8-22c55e.svg" alt="Version 1.1.8" />
  <img src="https://img.shields.io/badge/platform-Android%207.0%2B-green.svg" alt="Android 7.0+" />
  <img src="https://img.shields.io/badge/Kotlin-2.x-7F52FF.svg" alt="Kotlin" />
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4.svg" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/SIP-PJSIP-22c55e.svg" alt="PJSIP" />
</p>

<p align="center">
  VoiPhone is Samim Mandal's own SIP softphone for Android — register your own SIP
  account and make and receive real internet calls, with a clean dialer, contacts,
  favourites and full call control.
</p>

<p align="center">
  <a href="https://github.com/TheSMandal/VoiPhone/releases">Download</a> •
  <a href="https://github.com/TheSMandal/VoiPhone/issues">Report an issue</a>
</p>

---

## About

VoiPhone is a native Android SIP (Session Initiation Protocol) softphone. You bring
your own SIP provider — server, domain, username and password — and VoiPhone handles
registration, calling, audio and call history on your phone.

- **Your provider, your account** — no account with us, no middleman for your calls.
- **Phone-first** — built for your phone, in portrait, with a stable dialler you can
  reach with one thumb.
- **Light & dark mode** — Dark, Light, or System Default, from Settings.
- **Private by design** — SIP credentials are stored with Android Keystore-backed
  encryption, and passwords are never shown in the UI.

## Features

### Calling
- **SIP registration** — register one or more SIP accounts (UDP / TCP / TLS),
  with registration status shown on every screen.
- **Direct dialling** — call a number, a SIP URI (`sip:1001@192.168.1.100`), an IP
  address or a domain. Invalid input shows a plain-language error.
- **Incoming & outgoing calls** — full-screen incoming call screen that works
  from the lock screen, with accept, decline and silence.
- **In-call controls** — mute, speaker, Bluetooth audio routing, hold / resume,
  in-call dialpad (DTMF), and call transfer where supported.
- **Call recording** — record calls on your device and play, browse or export
  them from Recordings.
- **Call history** — all, incoming, outgoing and missed calls, grouped by date,
  with duration, redial and delete.

### Dialler
- **Recent calls above a stable dialler pad** — the Recents list sits above the
  keypad and scrolls on its own; the dialler stays fixed in place while you scroll.
  Pull Recents up and the dialler slides down out of the way so you can see every
  recent call, then slides back when you pull down.
- **Customizable dial pad** — keypad size, button spacing, haptics and key tones
  (Settings → Dial Pad Customization).
- **Call Screen Studio** — 20 stock call-screen designs (Vivo, Oppo, Realme, Motorola, Google Pixel, iPhone, Samsung, OnePlus, Xiaomi, Huawei, Nothing, Sony, Honor, ASUS, Nokia, Tecno, Infinix, Lenovo, LG, HTC), selectable in Settings → Call Screen Studio, with background, accent colour, avatar style and caller-name size customisation.
- **Favourites & Speed Dial** — star contacts and call them in one tap from a
  two-column favourites grid.

### Accounts & network
- **Multiple SIP accounts** — server, domain, port, username, authentication ID,
  password, outbound proxy and transport per account; enable / disable, test
  registration and re-register from the app.
- **NAT traversal** — STUN, TURN and ICE support, DNS resolution and network
  monitoring, with SIP and network diagnostics screens.
- **Codecs** — Opus, G.722, PCMU (G.711u) and PCMA (G.711a), with codec priority
  settings and audio quality controls (echo cancellation, noise suppression,
  automatic gain control).
- **Country & international dialling** — default country (India +91) and number
  prefix normalisation.

### Privacy & reliability
- **Blocked numbers & spam rules** — block unwanted numbers, anonymous callers or
  specific prefixes.
- **Do Not Disturb (DND)** — silence ringtone and vibration, with a schedule and
  favourite-caller exceptions.
- **Reliable incoming calls** — background service, battery-optimisation and
  wake-lock settings so incoming calls keep working.
- **Diagnostics** — SIP server reachability, DNS, registration state and last
  error, in human-readable form.

## Screenshots

<p align="center">
  <img src="public/assets/aistudio/Screenshot_20261026_184938_bb4afba9.jpg" alt="VoiPhone home screen" width="280" />
  <img src="public/assets/aistudio/Screenshot_20261026_184940_76bd1eab.jpg" alt="VoiPhone dialler" width="280" />
</p>

## Installation

### What you need
- An Android phone or tablet running **Android 7.0 (API 24) or newer**.
- About **30 MB** of free space (each APK is ~25 MB).
- Permission to install apps from outside the Play Store (your browser will ask once).

### Step 1 — Download the APK
1. Open the [**Releases page**](https://github.com/TheSMandal/VoiPhone/releases).
2. Open the latest release (for example `v1.1.8`).
3. Download the APK for your phone's CPU (most modern phones are
   **arm64-v8a**; older/32-bit phones use **armeabi-v7a**; Intel-based
   phones/tablets use **x86_64** or **x86**; **universal** contains all
   four and works everywhere but is the largest file):
   - `VoiPhone-1.1.8-arm64-v8a.apk` — most Android phones (64-bit ARM)
   - `VoiPhone-1.1.8-armeabi-v7a.apk` — older 32-bit ARM phones
   - `VoiPhone-1.1.8-x86_64.apk` — 64-bit Intel phones/tablets
   - `VoiPhone-1.1.8-x86.apk` — 32-bit Intel phones/tablets
   - `VoiPhone-1.1.8-universal.apk` — all CPUs in one file

> If you installed the earlier **v1.1** release, **uninstall it first**:
> v1.1 was signed with a debug certificate and v1.1.1 uses the real
> release certificate, so Android will refuse to install over it
> ("App not installed"). Uninstall, then install the new APK.

### Step 2 — Install it
1. Open the downloaded APK file.
2. If your phone asks, allow your browser to **"Install unknown apps"** (one-time permission).
3. Tap **Install**, then **Open**.

### Step 3 — Set up your SIP account
1. Open **Settings → SIP Accounts** (or tap **Accounts**).
2. Tap **Add account** and fill in:
   - **Display name** — e.g. "Home" or "Office"
   - **SIP server** — your provider's server address
   - **Domain** and **Port** (usually 5060, or 5061 for TLS)
   - **Username** and **Authentication ID**
   - **Password**
   - **Outbound proxy** (if your provider needs one)
   - **Transport** — UDP, TCP or TLS
3. Save, then check the header — it should show **✓ Registered**.
   If it does not, open **Settings → Diagnostics** for the reason
   (wrong password, server unreachable, DNS failed, and so on).

## Updating

When a new version is released, download the new APK from the
[**Releases page**](https://github.com/TheSMandal/VoiPhone/releases) and install
it over the old one — your accounts, contacts and history stay as they are.

## Build from source

```bash
# JDK 11 or newer, Android SDK with API 36
./gradlew assembleRelease
```

The release APK is built at `app/build/outputs/apk/release/app-release.apk`.

Release signing reads its keystore from environment variables (see
`app/build.gradle.kts`):

| Variable | Purpose |
|---|---|
| `KEYSTORE_PATH` | Path to the release keystore (`.jks`) |
| `STORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key password (key alias `upload`) |

Never commit a keystore or a password. The repository's `.gitignore` already
excludes `*.jks` and `local.properties`.

**App details**

- **Package:** `com.aistudio.voiphone.kxmpzq`
- **Version:** 1.1.8 (`versionCode` 10)
- **minSdk:** 24 (Android 7.0) · **targetSdk:** 36
- **Stack:** Kotlin, Jetpack Compose, Material 3, Room, Coroutines/Flow,
  PJSIP (`pjsua2`) for the SIP engine
- **Design by:** Samim Mandal

## Built on DialDuo

VoiPhone's SIP engine is based on
[DialDuo](https://github.com/nazimunaeem/DialDuo) — the open-source Dialer +
SIP Calling Client for Android by **Nazim U. Naeem** (the continuation of his
[IPDial](https://github.com/nazimunaeem/IPDial) project). A reference copy of
the IPDial project is kept in this repository under `.ipdial_ref/` (it is
reference material only; the VoiPhone app itself lives in `app/`).

## Contributing & issues

Found a bug, or want a feature? Open an
[issue](https://github.com/TheSMandal/VoiPhone/issues) with what happened, what
you expected, and your app version (Settings → About VoIPhone). Pull requests
are welcome.

## License

VoiPhone is licensed under the **GNU General Public License v3.0 (GPL-3.0)** —
the same license as the [DialDuo](https://github.com/nazimunaeem/DialDuo)
engine it is built on. You are free to use, study, share and modify it under
the terms of that license; if you distribute a modified version, you must
share your source code under the same license. Read the full license text at
[gnu.org/licenses/gpl-3.0](https://www.gnu.org/licenses/gpl-3.0.html) or in the
`LICENSE` file of the DialDuo repository.
