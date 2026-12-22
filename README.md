<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Ringiva logo" width="128" />
</p>

<h1 align="center">Ringiva</h1>

<p align="center"><b>Premium modern SIP / VoIP calling, made simple.</b></p>

<p align="center">
  <img src="https://img.shields.io/badge/version-1.1.24-22c55e.svg" alt="Version 1.1.24" />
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
- [What's new in 1.1.24](#whats-new-in-1124)
- [What's new in 1.1.23](#whats-new-in-1123)
- [What's new in 1.1.22](#whats-new-in-1122)
- [What's new in 1.1.21](#whats-new-in-1121)
- [What's new in 1.1.20](#whats-new-in-1120)
- [What's new in 1.1.19](#whats-new-in-1119)
- [What's new in 1.1.18](#whats-new-in-1118)
- [What's new in 1.1.17](#whats-new-in-1117)
- [What's new in 1.1.16](#whats-new-in-1116)
- [What's new in 1.1.15](#whats-new-in-1115)
- [What's new in 1.1.14](#whats-new-in-1114)
- [What's new in 1.1.13](#whats-new-in-1113)
- [What's new in 1.1.12](#whats-new-in-1112)
- [What's new in 1.1.11](#whats-new-in-1111)
- [What's new in 1.1.10](#whats-new-in-1110)
- [What's new in 1.1.9](#whats-new-in-119)
- [What's new in 1.1.8](#whats-new-in-118)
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

## What's new in 1.1.24

- **Echo cancellation on by default, route-aware.** AEC is back on by
  default to remove the slight echo heard with it fully off, but the
  canceller tail now follows the audio route: full strength on the
  loudspeaker, gentle on earpiece, wired headset and Bluetooth — so
  your outgoing voice stays clear instead of garbled. The AEC switch
  remains in Settings → Call Quality; turning it off disables the
  software canceller on every route.
- **Mute fixed.** Mute previously silenced what you heard while your
  microphone stayed open. It now mutes your microphone only — the
  other party hears silence, you keep hearing them — and stays muted
  across earpiece/speaker switches and hold/un-hold. Call volume and
  microphone/listening gains now run in their intended directions.
  No UI changes. Installs over v1.1.23 without uninstall.

## What's new in 1.1.23

- **Clearer outgoing voice.** The software echo canceller is now off
  by default, so it no longer double-processes your voice on top of
  the phone's own call-audio processing — the cause of garbled,
  cut-up speech heard by the other party. The AEC switch remains in
  Settings → Call Quality if you ever need it back on.
- **Call-audio engine hardening.** The sound device is no longer
  restarted on every call; it reopens only when a device is actually
  missing, and the audio bridge is rebuilt at call confirmation,
  un-hold, route change and network change. Codec priorities are now
  explicit for every compiled codec (G.722 → PCMA → PCMU → iLBC →
  GSM, telephone-event for DTMF), microphone gain and jitter-buffer
  values match the upstream engine, and your chosen earpiece /
  speaker / Bluetooth route is honoured instead of being overridden.
- **Phone-like volume keys.** The volume rocker now follows call
  state (ring stream while ringing, voice-call stream in a call),
  and pressing a volume key while an incoming call rings silences
  the ringtone without rejecting the call.
- **Registration honesty.** Authentication failures are shown
  accurately and are no longer retried automatically on every
  foreground; account host/proxy values are sanitised before use,
  and a busy engine reports an honest status instead of a stale one.
  No UI changes. Installs over v1.1.22 without uninstall.

## What's new in 1.1.22

- **Incoming calls now survive the phone sitting idle in a pocket.**
  The SIP registration used to lapse while the phone idled and nothing
  repaired it — not even opening the app; only placing an outgoing call
  brought incoming calls back. Now the app re-registers on every
  foreground, and a recurring heartbeat re-registers every 15 minutes
  and re-arms the watchdog, so a second or tenth idle kill is revived
  just like the first. The account badge also stops showing a stale
  "Registered": it shows "Registering" until the server answers.
  No new permissions, no UI changes. Installs over v1.1.21 without
  uninstall.

## What's new in 1.1.21

- **About section email updated** — the contact email shown in
  Settings → About is now hello.ringiva@gmail.com.
- **App icon is now properly round** — the header logo and the
  launcher icon are a clean green circle, as they should be. Installs
  over v1.1.20 without uninstall.

## What's new in 1.1.20

- **Incoming calls now arrive when the app is closed or swiped away**
  — closing the app used to kill the whole calling stack with it, so a
  call from another phone never rang until the app was opened again.
  The background call service now restarts itself when the app is
  swiped away, and a watchdog wakes the app again shortly after if the
  phone stopped it anyway, so the account stays registered and
  incoming calls keep arriving. On phones that kill background apps
  aggressively (Vivo, Xiaomi, Oppo and similar), also set Ringiva's
  battery use to Unrestricted, turn Autostart on, and lock Ringiva in
  the recents screen — see Settings → Reliable Incoming Calls for the
  exact steps for your phone. Installs over v1.1.19 without uninstall.

## What's new in 1.1.19

- **A partial number no longer shows a contact's name** — typing only a
  few digits (e.g. "9775") used to show the contact saved under the full
  number as if you were calling them, and the call screen
  showed that name with the short number. A contact's name now appears
  only when the dialled digits exactly match the saved number. The live
  search still suggests matches, but tapping one fills the full number
  into the dial field first — the call always dials exactly what the
  field shows. Old history rows that stored the wrong name this way are
  repaired once, automatically.
- **A saved account registers immediately and stays registered** — saving
  an account used to only write it to the list; the live connection kept
  running the old settings until the app restarted, so the badge could
  say "Registered" while calls ended at once. Saving now registers the
  account in the live engine at once, and the badge shows "Registering"
  until the server answers. Account settings also gain a "Stay
  registered" switch (on by default): while it is on, the account stays
  registered automatically — app open or not, foreground or background,
  across reboots and network changes. Turning it off unregisters the
  account and stops automatic registration.
- **Notifications can be switched off one by one** — Settings now has a
  Notifications section with a separate switch for each notification
  the app shows: incoming call, active call, silenced (DND) calls, and
  the background service. All are on by default, exactly as before.
  The full-screen incoming call still arrives with every switch off.
  Installs over v1.1.18 without uninstall.

## What's new in 1.1.18

- **The top "RECORDING" pill on the call screen is gone** — recording is
  now shown only where it is used: a live recording timer (mm:ss) under
  the "Stop Rec" button, ticking every second while recording runs, and
  hidden when recording is off. Nothing else on the call screen changed.
- **In-app updates** — on every launch the app checks GitHub for a newer
  release and shows a small popup with the new version and a short
  changelog, with Update and Cancel. Update downloads the new version
  and opens the system installer; Cancel only dismisses that showing,
  and the popup returns on the next launch until the app is updated.
  The popup follows the app's theme (dark in dark mode, light in light
  mode). Settings also has a "Check for updates" entry that runs the
  same check on demand — it shows the same popup when a newer version
  exists, or a brief "You're on the latest version" message when the
  app is already up to date. Installs over v1.1.17 without uninstall.

## What's new in 1.1.17

- **Registration can no longer silently go to a stale server** — a saved
  account could hold two different server addresses (domain vs server),
  and registration used one while the test showed the other, so a working
  server looked dead with a timeout. Registration, the registration test
  and outgoing calls now all use one single registrar address, saved
  accounts are checked and repaired when the app starts and when they are
  saved, and the test dialog shows the real registrar address it tested.
- **A stored password that cannot be read no longer kills the account** —
  the old account stays registered until the new password is proven good,
  and the account is shown as "Needs Attention" with the reason instead
  of a bare failure.
- **Outbound Proxy is now visible** — an optional field in the account's
  Advanced section, so a proxy can no longer steer calls invisibly.
- **SIP signalling no longer uses STUN** (same as DialDuo) and each
  account is pinned to its own transport, so replies from a private
  provider server find their way back. Installs over v1.1.16 without
  uninstall.

## What's new in 1.1.16

- **The automatic "Paste" pill on the Dial screen is gone** — whenever
  the clipboard held a number, a "Paste \<number\>" pill used to appear
  above the keypad every time the app opened. Nothing is pasted or read
  automatically any more. Paste still works by hand: long-press the
  number field (even when it is empty) and tap Paste — Copy is in the
  same menu. Installs over v1.1.15 without uninstall.

## What's new in 1.1.15

- **Call recording no longer crashes the app** — tapping Record during
  a call used to exit the app with no message: the recorder was created
  on the main thread, which PJSIP rejects. Recording now runs on
  PJSIP's own thread, so Record starts and stops cleanly and the
  recording is saved with both sides audible.
- **Network Diagnostics now shows real values** — the STUN & DNS probe
  runs by itself when the screen opens (no need to tap the button), the
  STUN test uses your account's configured server with a public
  fallback, and the DNS lookup checks your SIP account's real server
  instead of the old sample domain. When a check genuinely fails, the
  screen now says why instead of showing "Unavailable". Installs over
  v1.1.14 without uninstall.

## What's new in 1.1.14

- **Telecom Phone Account now really fixes itself** — the Reliable
  Incoming Calls screen used to show "Registration failed: Neither user
  … has android.permission.READ_PHONE_NUMBERS" forever, because the
  app never declared that permission and the Fix button just retried
  the same failing call. The permission is now declared, and Fix asks
  for it first: tap Fix, allow the Phone permission, and the row turns
  Ready. If you deny it, the screen tells you to allow the Phone
  permission in Settings, and the next Fix tap opens the app's
  Settings page.
- **The "Matched Contact" line above the typed number is gone** —
  typing a number no longer shows the single matched contact name
  above the big dialled digits. The typed number, the "Save as
  Contact" button (when no contact matches) and the live-search match
  list above the keypad are unchanged. Installs over v1.1.13 without
  uninstall.

## What's new in 1.1.13

- **Ringiva — the app has a new name** — VoiPhone is now **Ringiva**,
  everywhere: the launcher name, the header, About, Settings, notifications,
  and the code. The new package name is `app.netlify.ringiva`, so this is a
  **new app** on your phone, not an update: **uninstall VoiPhone first**,
  then install Ringiva. Your accounts, contacts and call history do **not**
  carry over — add your SIP account again after installing. Everything else
  works exactly as in v1.1.12 (dial-pad live search, T9, green highlight,
  tap a match to call). The green V logo stays for now, until the new
  Ringiva logo is picked.

## What's new in 1.1.12

- **Dial-pad live search, like Vivo** — typing digits on the dial pad
  now shows matching contacts and recent calls ABOVE the keypad, live
  as you type (typing "80012" finds 8001274049, 180012009011 and
  +918001228794 — matches anywhere inside the number). It also matches
  contact names by T9 (2=ABC, 3=DEF … 9=WXYZ), and the matched digits
  or letters are highlighted in green. Tapping a match calls that
  number directly, without typing the full number — just like Vivo.
  Clearing the field brings the normal recents back. Nothing else in
  the dialer changed.

## What's new in 1.1.11

- **Recents text slightly smaller** — v1.1.10 made the Recents number/name
  20sp, which turned out a touch too big on the phone. It is now 17sp —
  still clearly bigger than the old 14sp, just not as large as 20sp. The
  second line and the time go with it (14sp → 13sp). The direction arrow
  (20sp), the All/Missed toggle, the "West Bengal, India" state line and
  the Contacts sizes are unchanged. Both the dial-tab recents and the
  full Recents screen are updated.

## What's new in 1.1.10

- **Backspace now really renders at full size** — the dial-pad backspace
  tag was drawn at ~11×7dp instead of the designed 30×19dp (the drawing
  code shrank the path twice). It now renders at the full 30×19dp, so it
  looks as big as Vivo's. White outline in dark mode, black outline in
  light mode.
- **Ringtones now play in the preview** — tapping Play in Settings →
  Ringtone used to fail silently: the old player swallowed every error,
  so a failure was invisible. Playback is now a robust player that
  reports the real problem: if the ring volume is off or the phone is
  in silent mode it says so and tells you to raise the ring volume; a
  broken file falls back to the phone's default ring on an incoming
  call. The four built-in tones, the phone's own ringtones and custom
  files all play; Silent stays silent.
- **Back goes to the previous page** — system Back (and the back gesture)
  used to jump straight to Dial from any screen. The app now keeps a
  real back stack: Back from Ringtone returns to Settings, from Studio
  to Settings, from Add Account to Accounts, from the Contacts tab to
  Dial — and Back on Dial exits the app as before. During a call, Back
  never dismisses the call screen; on the in-call Contacts overlay it
  returns to the call.
- **No design name on real call screens** — the incoming screen used to
  print the selected call-screen design's name ("iPhone · iOS", "Vivo ·
  Android" …) under the caller. Real call screens never show a design
  name now, for any of the 20 designs. The name still shows in the
  Call Screen Studio list, where designs are picked.
- **Unsaved caller shows only the +91 number, once** — when the provider
  sends the raw digits as the caller's display name, Ringiva used to
  show them as the name ("919775663225") with the formatted number
  ("+91 97756 63225") as a second line. A name that IS the number — in
  any format — is now rejected everywhere, so an unsaved caller shows
  only "+91 97756 63225", once, with no second line. A real name sent
  by the provider still shows.
- **End Call button is compact** — on the iPhone, Google, OnePlus and
  Xiaomi call screens the red End Call pill used to stretch across the
  whole screen. It is now a compact centred pill (~240dp wide), with
  the height unchanged at 56dp. The other 16 circle designs are
  untouched.
- **Recents match Vivo's size — and show the caller's state** — the
  Recents rows were too small: the number/name is now 20sp (was 14sp),
  the incoming/outgoing/missed arrow is bigger, the call time is
  14sp (was 11sp), and the All/Missed toggle text is 15.5sp in a
  larger pill. Under an unsaved number, the second line now shows
  which state the call came from — e.g. "West Bengal, India" for
  +91 97756 63225 — from the number's series, like Vivo's dialler.
  The state shows only when the series is known for certain; unknown
  series show no second line (never guessed). Saved callers still
  show name + number. Both the dial-tab recents and the full Recents
  screen are updated.
- **Contacts title and search box are bigger** — "Contacts" is now
  27sp (was 22sp) and the search pill is 48dp tall (was 31dp) with a
  larger icon and 16sp text, matching Vivo's size. The contact rows
  themselves are unchanged.

## What's new in 1.1.9

- **Ringtone** — choose the sound for incoming calls in Settings → Ringtone:
  four tones built into the app, any sound from your phone's own ringtone
  list (system picker), or your own audio file as a custom ringtone — plus
  the phone's default ringtone and Silent. The chosen sound really plays
  when a call comes in.
- **Incoming caller name fixed** — an incoming call from an unsaved number
  used to show the raw address (`<sip:9197…@10.22.254.2:5060>`) as the name.
  Now it shows only the mobile number with +91; a saved number shows the
  saved name + the number. The same fix covers the Recents list, the
  call-detail dialog, the dial-tab recents, the recordings list, the
  active/outgoing screen and the lock-screen notification — a raw SIP
  address is never shown as a name anywhere. If your provider sends the
  caller's name in the call (P-Asserted-Identity / Remote-Party-ID, the
  CNAP name), Ringiva shows it; saved name first, then the network name,
  then the number. Alliance currently sends no name, so unsaved callers
  show the number.
- **Favourites start empty** — contacts starred in the phone's own Contacts
  app no longer become Ringiva favourites by themselves, and the same
  person with the number written two ways no longer appears twice.
  Favourites now hold only what you star inside Ringiva. One-time
  cleanup on this update clears the old auto-added favourites.
- **Telecom account Fix now works** — the Reliable Incoming Calls screen
  shows the real state: if the calling account is switched off in system
  settings, Fix takes you to the exact system screen to switch it on;
  if registration failed, it says why. The account is also re-registered
  whenever the app comes to the foreground and after SIP registers.
- **Call Screen Studio applies at once** — tapping a design now applies it
  immediately (no Apply step, no lost choice when you go back). The 20
  design previews now show each design's real answer gesture, and the
  incoming screen shows the selected design's name, so designs are easy
  to tell apart.
- **Do Not Disturb works like the phone's** — DND now silences instead of
  rejecting: with "Directly Reject" off (default), calls arrive silently
  — no ring, no vibration, no pop-up, no screen wake — just a quiet
  notification you can answer from; unanswered calls show as Missed.
  Favourites still ring when allowed. Turn "Directly Reject" on and the
  caller hears busy, as before. Blocked numbers are always rejected.
- **Backspace verified** — the dial-pad backspace was checked against the
  approved Vivo design in both modes: white outline tag + X in dark mode,
  black outline in light mode. No change was needed.

## What's new in 1.1.8

- **Call Screen Studio** — 20 call-screen designs from the world's biggest phone
  brands (see below). Pick one in Settings → Call Screen Studio, customise it
  (background, accent colour, avatar style, caller-name size), and every incoming,
  outgoing and active call uses your design.
- **Engine update** — real echo cancellation (the other party no longer hears their
  own voice back), calls survive a Wi-Fi → mobile-data switch, and more reliable
  DTMF (keypad tones) for IVR menus.

## Features

### At a glance

| Area | What you get |
|---|---|
| Calling | SIP registration, direct dialling, full-screen incoming calls, 6 in-call buttons, call recording, call history, incoming-call ringtone (built-in, phone or custom) |
| Dialler | Recents above a stable keypad, customizable dial pad, copy & paste, favourites & speed dial |
| Call Screen Studio | 20 brand designs that apply instantly on tap, background / accent / avatar / name-size customisation |
| Accounts & network | Multiple SIP accounts, STUN / TURN / ICE, Opus & G.711 codecs, echo cancellation |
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

## Installation

### What you need

- An Android phone or tablet running **Android 7.0 (API 24) or newer**.
- About **15 MB** of free space (each APK is about 5 MB; the universal APK is
  about 14 MB).
- Permission to install apps from outside the Play Store (your browser will ask once).

### Step 1 — Download the APK

1. Open the [**Releases page**](https://github.com/TheSMandal/Ringiva/releases).
2. Open the latest release (for example `v1.1.24`).
3. Download the APK for your phone's CPU (most modern phones are
   **arm64-v8a**; older/32-bit phones use **armeabi-v7a**; Intel-based
   phones/tablets use **x86_64** or **x86**; **universal** contains all
   four and works everywhere but is the largest file):
   - `Ringiva-1.1.24-arm64-v8a.apk` — most Android phones (64-bit ARM)
   - `Ringiva-1.1.24-armeabi-v7a.apk` — older 32-bit ARM phones
   - `Ringiva-1.1.24-x86_64.apk` — 64-bit Intel phones/tablets
   - `Ringiva-1.1.24-x86.apk` — 32-bit Intel phones/tablets
   - `Ringiva-1.1.24-universal.apk` — all CPUs in one file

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

- **Package:** `app.netlify.ringiva`
- **Version:** 1.1.24 (`versionCode` 26)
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
