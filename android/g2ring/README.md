# G2 Ring for Android: UNTESTED

> **Status: not tested.** This app builds and its protocol unit tests pass, but it has
> never been installed on a phone or run against the G2 glasses. Treat everything
> below as how it is *meant* to work.

An Android companion to the Flipper ring emulator (`flipper/apps/g2_ring`). It does two
jobs.

## 1. Fix the ring

The glasses sometimes forget the ring they were introduced to. When they do, they no
longer connect to the Flipper, and the fix is to send the introduction
(RING_CONNECT_INFO) again. Until now that needed a PC with the phone's Bluetooth off.

The app does it from the phone. It connects to the glasses' **left** arm alongside the
Even app (Android shares a bonded device's link between apps), sends the introduction,
and waits for the glasses to report the ring connected.

- **Introduce ring** / **Forget ring** for the address you enter (the Flipper shows its
  own on screen).
- **Fix ring** Quick Settings tile: the same introduction in one tap, using the saved
  address.
- **Ring hold = menu**: sets the ring long-press shortcut on the **right** arm. The Even
  app resets it whenever it reconnects.

What's known to work: the same message, written by hand with nRF Connect from the
phone, made the glasses reconnect to the Flipper. The app's bytes match that message.
What isn't known: whether the app's connection and write flow works as written.

## 2. Phone as ring (experimental)

The phone hosts the R1 GATT service (`bae80001-4f05-4503-8e65-3af1f7329d1f`) and answers
the glasses like the Flipper does: battery on subscribe, touch-enable and worn on `0x85`,
heartbeat on `0x89`. Buttons send scroll up/down, tap, back (double tap) and menu
(`0x09` tap-and-hold, then `0x08` release). The volume keys scroll while the app is open.

Enter the phone's Bluetooth address (Settings → About phone), tap **Start ring**, then
**Introduce this phone**.

Two reasons it may never connect:

- **Changing address.** The glasses dial the introduced address. Android advertises from
  a private address that changes every few minutes, and apps can't choose a fixed one.
  It might still work because the glasses are bonded to the phone and may resolve it.
- **Handle layout.** The glasses write the ring's CCCD straight to handle 19 (see
  `docs/R1-EMULATION.md` §4). Android picks the handles. The app logs where they landed
  and adds placeholder characteristics to line them up when it can.

The log at the bottom of the screen records each step, for diagnosis.

## Build

Needs JDK 17 or 21 (not 25) and the Android SDK (platform 35).

```bash
cd android/g2ring
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew testDebugUnitTest assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. Create `local.properties`
with `sdk.dir=<path to your Android SDK>` first. Requires Android 13 or later.

## Files

| File | What it does |
|---|---|
| `Proto.kt` | Framing, CRC, protobuf, introduce/shortcut messages, ring replies. Ported from `tools/g2-introducer/g2_ring_tool.py`. |
| `ProtoTest.kt` | Pins the bytes to the vectors the glasses accepted. |
| `Glasses.kt` | Central side: sends one message to an arm and waits for the ack. |
| `Ring.kt` | Peripheral side: the phone as the ring. |
| `RingService.kt` | Foreground service that keeps the ring running; saved addresses. |
| `FixRingTile.kt` | The "Fix ring" Quick Settings tile. |
| `MainActivity.kt` | The screen. |

`android/_wip/` is an older, abandoned attempt with a made-up protocol. Don't reuse it.
