<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Ringiva logo" width="128" />
</p>

<h1 align="center">Ringiva</h1>

<p align="center"><b>Premium modern SIP / VoIP calling, made simple.</b></p>

<p align="center">
  <img src="https://img.shields.io/badge/version-1.1.28-22c55e.svg" alt="Version 1.1.28" />
  <img src="https://img.shields.io/badge/platform-Android%207.0%2B-green.svg" alt="Android 7.0+" />
  <img src="https://img.shields.io/badge/Kotlin-2.x-7F52FF.svg" alt="Kotlin" />
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4.svg" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/SIP-PJSIP-22c55e.svg" alt="PJSIP" />
  <img src="https://img.shields.io/badge/license-GPL--3.0-blue.svg" alt="License: GPL-3.0" />
</p>

<p align="center">
  Ringiva is Samim Mandal's own SIP softphone for Android — register your own SIP
  account and make and receive real internet calls, with a clean dialer, contacts,
  favourites and full call control.
</p>

<p align="center">
  <a href="https://github.com/TheSMandal/Ringiva/releases">Download</a> •
  <a href="https://github.com/TheSMandal/Ringiva/issues">Report an issue</a>
</p>

## Contents

- [About](#about)
- [What's new in 1.1.28](#whats-new-in-1128)
- [What's new in 1.1.27](#whats-new-in-1127)
- [What's new in 1.1.26](#whats-new-in-1126)
- [What's new in 1.1.25](#whats-new-in-1125)
- [Features](#features)
- [Installation](#installation)
- [Setup guide](#setup-guide)
- [Updating](#updating)
- [Build from source](#build-from-source)
- [Contributing & issues](#contributing--issues)
- [License](#license)

---

## About

Ringiva is a native Android SIP (Session Initiation Protocol) softphone. You bring
your own SIP provider — server, domain, username and password — and Ringiva handles
registration, calling, audio and call history on your phone.

- **Your provider, your account** — no account with us, no middleman for your calls.
- **Phone-first** — built for your phone, in portrait, with a stable dialler you can
  reach with one thumb.
- **Light & dark mode** — Dark, Light, or System Default, from Settings.
- **Private by design** — SIP credentials are stored with Android Keystore-backed
  encryption, and passwords are never shown in the UI.

## What's new in 1.1.28

A focused incoming-call reliability fix. The design is unchanged.

- **No phantom ring after the caller hangs up.** Ringiva now checks
  that the exact incoming call is still alive before it sends
  180 Ringing, publishes the incoming screen, starts the ringtone or
  notification, or reports the call to the system. If the caller
  hangs up while the caller name, blocked list or DND checks are
  still running, the call is recorded once as Missed and nothing
  rings.
- **Ringing stops at once when the caller gives up.** A ringing
  session is cleared immediately on disconnect, so the ringtone,
  vibration, notification and full-screen call screen do not linger
  after the call has already ended.
- **Delayed alerts cannot resurrect an ended call.** The call
  service now carries the exact call id and refuses to post an
  incoming notification or launch the full-screen screen for a call
  that is no longer the live incoming session.

Installs over v1.1.27 without uninstall; accounts, contacts,
favourites, blocked numbers, history and recordings carry over.

## What's new in 1.1.27

A stability and honesty round after a full audit of the 1.1.26
networking changes. The design is unchanged; two small additions sit
inside existing screens.

- **Switch an account off without deleting it.** Every SIP account
  card now has an on/off switch: off unregisters at once (no incoming
  or outgoing calls on that account), on registers again. The badge
  honestly shows "Disabled", and switching the default account off
  promotes the next enabled one.
- **Crash report you can share.** If the app ever crashes, the report
  is saved on the phone and can now be viewed and shared from
  Settings → SIP Protocol Diagnostics, so a real cause can be found
  instead of guessed. The last two reports are kept.
- **Registration cannot get pinned to a bad route.** DNS SRV targets
  are validated, DNS answers are verified (and respect Private DNS),
  and if an SRV route fails registration falls back to the direct
  registrar instead of retrying a dead target forever.
- **NAT64/IPv6 hardening.** No account is recreated during a live
  call, a deleted or switched-off account cannot be resurrected by
  pending network work, a forced-IPv6 registration that times out
  reverts properly, and an explicit IPv4 setting is never overridden
  by a single DNS answer.
- **No cold-start stalls.** DNS lookups are time-bounded and a stale
  STUN cache can no longer stall app start after an ICE account is
  removed.
- **Caller names stay honest.** "Anonymous"/"Unknown"-style labels
  from the network are never shown as a person's name, and call
  history keeps your saved contact name first.
- **Small search and call fixes.** Bengali T9 highlighting no longer
  splits letters, Bengali digits in names match, and the in-call
  screen shows the real measured call quality when available.

Installs over v1.1.26 without uninstall; accounts, contacts,
favourites, blocked numbers, history and recordings carry over.

## What's new in 1.1.26

The remainders round: everything the audit left partial or limited
is now finished, plus IPv6/NAT64 networking. The design is unchanged;
new account options sit in the existing Advanced form.

- **Settings survive restarts again.** A defect in 1.1.25 made every
  saved preference silently fall back to its default on app restart
  (theme, DND, echo cancellation, codec choices and more). Fixed —
  what you set is what stays set.
- **IPv6, NAT64 and DNS SRV.** Accounts can now register over IPv6
  (IP Version: IPv4 / IPv6 / Dual in Advanced; IPv4 stays the
  default), carrier NAT64/464XLAT networks are detected and handled
  natively, and DNS SRV records are honoured for domains that
  publish them. Existing IPv4 accounts register exactly as before.
- **Real ICE / TURN / SRTP options.** Advanced now has an ICE switch,
  TURN server with username and password, and SRTP media encryption
  (Off / Optional / Mandatory, default Off) — all wired to the
  engine, none of them pretend controls.
- **Outbound Caller ID sent.** The Caller ID field is now sent as
  P-Asserted-Identity / Remote-Party-ID on registration and calls
  for providers that honour it.
- **Bengali T9 search.** Bengali-script contact names now match T9
  digit keys on the dialler, alongside the existing Latin search.
- **Navigation survives process death.** If Android kills the app in
  the background, you return to the exact screen stack you left.
- **Cleaner, smaller code.** Dead screens, dead settings, dead
  view-model methods and unused resources were removed with
  zero-caller proof; release shrinking rules were narrowed to what
  is provably needed. The unreachable call-transfer machinery was
  removed rather than left as a pretend feature.

Installs over v1.1.25 without uninstall; accounts, contacts,
favourites, blocked numbers, history and recordings carry over.

## What's new in 1.1.25

A full-app audit round: every screen, button and setting was checked
for fake controls, dead settings and upside-down logic, and the
findings were fixed in one build. The design is unchanged.

- **Calls that cannot get stuck.** A second incoming call while you
  are busy now gets a busy response and a Missed record instead of
  orphaning the live call; network switches mid-call re-negotiate
  audio instead of leaving one-way sound; registration no longer
  flaps when other networks come and go.
- **Privacy fixes.** Call recording no longer captures your voice
  while you are muted or on hold; lock-screen notifications no
  longer show the caller's name or number; release logs no longer
  carry phone numbers; backups no longer restore a half-working
  state on a new phone.
- **No more fake controls.** Diagnostics now report real results,
  dead switches (SIP URI display, auto-record promise, placeholder
  codec toggles) were removed or wired for real, contacts select
  mode actually acts on the selection, blocked prefix/anonymous
  rules can be created, and the dial-pad preview now matches the
  real keypad.
- **Settings that do what they say.** Account advanced settings
  (registration expiry, keep-alive, display name, user agent),
  DND schedule (now reachable, and DND + Silent no longer rings),
  background-service OFF is honoured, and the updater's Cancel
  really cancels the download.
- **Data safety.** Contacts sync no longer resurrects deleted
  contacts or creates duplicates; the database migrates properly
  instead of risking a wipe; destructive actions ask first;
  password storage failures are shown instead of silently weakening
  security.
- **Engine honesty.** TLS verifies certificates and never silently
  downgrades; ICE/TURN work when you configure them; hold, DTMF,
  routing state and transfer report what actually happened.

Installs over v1.1.24 without uninstall; accounts, contacts,
favourites, blocked numbers, history and recordings carry over.

## Features

### At a glance

| Area | What you get |
|---|---|
| Calling | SIP registration, direct dialling, full-screen incoming calls, 6 in-call buttons, call recording, call history, incoming-call ringtone (built-in, phone or custom) |
| Dialler | Recents above a stable keypad, customizable dial pad, copy & paste, favourites & speed dial |
| Call Screen Studio | 20 brand designs that apply instantly on tap, background / accent / avatar / name-size customisation |
| Accounts & network | Multiple SIP accounts, STUN / TURN / ICE, G.722 & G.711 codecs, echo cancellation |
| Privacy & reliability | Blocked numbers, Do Not Disturb (phone-like silence — no ring, no pop-up, Missed if unanswered), reliable background incoming calls, diagnostics |

### Calling

- **SIP registration** — register one or more SIP accounts (UDP / TCP / TLS),
  with registration status shown on every screen.
- **Direct dialling** — call a number, a SIP URI (`sip:1001@192.168.1.100`), an IP
  address or a domain. Invalid input shows a plain-language error.
- **Incoming & outgoing calls** — full-screen incoming call screen, shown across
  the whole display even when the phone is locked, you are inside another app,
  or Ringiva is not open, with accept, decline and silence.
- **In-call controls** — exactly six working buttons: Mute, Keypad, Speaker, Hold,
  Record and Contacts.
- **Incoming call ringtone** — pick the sound in Settings → Ringtone: four
  built-in tones, your phone's own sounds (system picker), or your own
  audio file as a custom ringtone; the phone's default ringtone and
  Silent are also available.
- **One Speaker button** — tap to cycle Earpiece → Loudspeaker → Bluetooth.
  Bluetooth appears in the cycle only while a Bluetooth audio device is actually
  connected; long-press opens the audio-output chooser.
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
- **Copy & paste** — long-press the number field to copy or paste a number.
- **Favourites & Speed Dial** — star contacts and call them in one tap from a
  two-column favourites grid.

### Call Screen Studio

Twenty designs, each with its own look for incoming, outgoing and active calls —
pick yours in **Settings → Call Screen Studio**, then customise the background,
accent colour, avatar style and caller-name size, or reset to the stock look.

Vivo OriginOS · Oppo ColorOS · Realme UI · Motorola Stock Android · Google Pixel ·
iPhone iOS · Samsung One UI · OnePlus OxygenOS · Xiaomi HyperOS · Huawei HarmonyOS ·
Nothing OS · Sony Xperia · Honor MagicOS · ASUS ZenUI · Nokia HMD · Tecno HiOS ·
Infinix XOS · Lenovo ZUI · LG UX · HTC Sense

### Accounts & network

- **Multiple SIP accounts** — server, domain, port, username, authentication ID,
  password, outbound proxy and transport per account; enable / disable, test
  registration and re-register from the app.
- **NAT traversal** — STUN, TURN and ICE support, DNS resolution and network
  monitoring, with SIP and network diagnostics screens.
- **Codecs** — G.722, PCMA (G.711a), PCMU (G.711u), iLBC and GSM, with codec
  priority settings and route-aware echo cancellation.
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

## Installation

### What you need

- An Android phone or tablet running **Android 7.0 (API 24) or newer**.
- About **15 MB** of free space (each APK is about 5 MB; the universal APK is
  about 14 MB).
- Permission to install apps from outside the Play Store (your browser will ask once).

### Step 1 — Download the APK

1. Open the [**Releases page**](https://github.com/TheSMandal/Ringiva/releases).
2. Open the latest release (for example `v1.1.28`).
3. Download the APK for your phone's CPU (most modern phones are
   **arm64-v8a**; older/32-bit phones use **armeabi-v7a**; Intel-based
   phones/tablets use **x86_64** or **x86**; **universal** contains all
   four and works everywhere but is the largest file):
   - `Ringiva-1.1.28-arm64-v8a.apk` — most Android phones (64-bit ARM)
   - `Ringiva-1.1.28-armeabi-v7a.apk` — older 32-bit ARM phones
   - `Ringiva-1.1.28-x86_64.apk` — 64-bit Intel phones/tablets
   - `Ringiva-1.1.28-x86.apk` — 32-bit Intel phones/tablets
   - `Ringiva-1.1.28-universal.apk` — all CPUs in one file

> **1.1.13 is a new app — uninstall VoiPhone first.** Ringiva uses the
> new package name `app.netlify.ringiva`, so Android treats it as a different
> app: it cannot install over VoiPhone. Uninstall VoiPhone, then install
> Ringiva, then add your SIP account again — accounts, contacts and call
> history do not carry over.
>
> If you installed the earlier **v1.1** release, **uninstall it first**:
> v1.1 was signed with a debug certificate and later versions use the real
> release certificate, so Android will refuse to install over it
> ("App not installed"). Uninstall, then install the new APK.

### Step 2 — Install it

1. Open the downloaded APK file.
2. If your phone asks, allow your browser to **"Install unknown apps"** (one-time permission).
3. Tap **Install**, then **Open**.

## Setup guide

Follow these steps once, right after installing — then Ringiva is ready
to use every day.

### 1. Grant permissions

When the app asks, allow **Microphone** (for calls), **Phone** (for call
handling), **Contacts** (to see and call your contacts) and
**Notifications** (for incoming-call alerts). Without the microphone
permission, the other person will not hear you.

### 2. Add your SIP account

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

> **Where do I get a SIP account?** From your SIP provider — your office
> phone system, your broadband provider, or any SIP service. The provider
> gives you the server address, username and password; Ringiva cannot
> create an account for you.

### 3. Make incoming calls reliable

So that every call reaches you — even when the phone is locked, you are
inside another app, or Ringiva is not open — open
**Settings → Reliable Incoming Calls** and follow what it shows. It checks
the real state of each item and takes you to the exact phone setting:

- **Full-screen intent** (Android 14+) — lets incoming calls fill the
  whole display.
- **Display over other apps** — lets the call screen appear above other apps.
- **Battery optimisation off** — stops the phone from killing Ringiva in
  the background.

### 4. Pick your call screen

Open **Settings → Call Screen Studio**, tap any of the 20 designs to
select it, and customise the background, accent colour, avatar style and
caller-name size if you like. Every call from now on uses your design.

### 5. Pick your ringtone

Open **Settings → Ringtone** and choose the sound for incoming calls: one
of the four built-in tones, a sound from your phone's own ringtone list,
or your own audio file as a custom ringtone. Tap the play button to hear
a sound before choosing it.

### 6. Make your first call

Dial a number you know, or a contact, and check that both sides can hear
each other. During the call, try the six buttons — Mute, Keypad, Speaker,
Hold, Record and Contacts. If the other person hears their own voice
echoing back, open **Settings → Call Quality** and check that
**Echo cancellation** is on.

## Updating

When a new version is released, download the new APK from the
[**Releases page**](https://github.com/TheSMandal/Ringiva/releases) and install
it over the old one — your accounts, contacts and history stay as they are.

> This does **not** apply to the 1.1.12 → 1.1.13 move: 1.1.13 is a new app
> (new package name), so VoiPhone must be uninstalled first and nothing
> carries over. From 1.1.13 onward, updates install over Ringiva as normal.

## Build from source

```bash
# JDK 17, Android SDK with API 36
./gradlew assembleRelease
```

This builds five signed APKs in `app/build/outputs/apk/release/` —
one per CPU (`app-arm64-v8a-release.apk`, `app-armeabi-v7a-release.apk`,
`app-x86-release.apk`, `app-x86_64-release.apk`) plus
`app-universal-release.apk`. Unit tests run with
`./gradlew testDebugUnitTest`.

Release signing reads its keystore from environment variables (see
`app/build.gradle.kts`):

| Variable | Purpose |
|---|---|
| `KEYSTORE_PATH` | Path to the release keystore (`.jks`) |
| `STORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias (defaults to `upload`) |
| `KEY_PASSWORD` | Key password |

Never commit a keystore or a password. The repository's `.gitignore`
excludes keystores (`*.jks`, `*.keystore`, `*.p12`, `*.pfx`), `.env*`
and `local.properties`.

**App details**

- **Package:** `app.netlify.ringiva`
- **Version:** 1.1.28 (`versionCode` 30)
- **minSdk:** 24 (Android 7.0) · **targetSdk:** 36
- **Stack:** Kotlin, Jetpack Compose, Material 3, Room, Coroutines/Flow,
  PJSIP (`pjsua2`) for the SIP engine
- **Design by:** Samim Mandal

## Contributing & issues

Found a bug, or want a feature? Open an
[issue](https://github.com/TheSMandal/Ringiva/issues) with what happened, what
you expected, and your app version (Settings → About Ringiva). Pull requests
are welcome.

## License

Ringiva is licensed under the **GNU General Public License v3.0 (GPL-3.0)**.
You are free to use, study, share and modify it under the terms of that
license; if you distribute a modified version, you must share your source
code under the same license. Read the full license text at
[gnu.org/licenses/gpl-3.0](https://www.gnu.org/licenses/gpl-3.0.html).
