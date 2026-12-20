# NETRAX

A free, offline-first Android app that turns an old phone into a home CCTV recorder (NVR).
The **hub** phone pulls video from IP cameras over the home Wi-Fi and records it 24/7 to its
own memory card, so footage survives if a camera is stolen. No subscriptions, no cloud, no
port forwarding.

**Status: Phase 1 (MVP), reliable backup.** See the [plan](https://claude.ai/artifact/AnuVsYWJso3nApgxu2ixV2)
and [Phase 1 unit of work](aidlc-docs/inception/phase-1-unit.md).

## What Phase 1 does

- Records both Tapo C320WS cameras (RTSP `stream1`, 2560×1440 H.264) in 5-minute MP4 segments,
  copied straight from the camera with no re-encoding, so an old phone stays cool.
- Reconnects within seconds after a Wi-Fi drop or camera reboot, and closes each segment cleanly.
- Survives crashes and power cuts: every segment has a small sidecar index, and an unfinished
  segment is repaired on the next start instead of being lost.
- Cleans up storage: keeps 8% of the card free, deletes the oldest footage first, deletes
  footage older than 14 days, never touches starred recordings.
- Watches the hub phone: battery, temperature, charger, storage.
- Alerts the family through the free [ntfy](https://ntfy.sh) app: camera offline over 2 minutes,
  recording failed, card missing or full, phone hot, unplugged or draining, and **hub silent**
  (a scheduled ntfy message the hub keeps postponing; it is delivered only if the hub stops).
- Restarts itself: foreground service, start on boot, WorkManager watchdog every 15 minutes.
- Live view (on home Wi-Fi) and playback with a 24-hour coverage bar per camera.

Phone cameras, viewer mode, Tailscale remote access, face recognition and fall detection
come in later phases.

## Set up the hub

See [docs/SETUP.md](docs/SETUP.md).

## Project layout

| Path | What |
|---|---|
| `core/` | Pure Kotlin, tested on the JVM: RTSP client, H.264 depacketizer, MP4 writer and crash repair, segmenter, recorder loop, retention, alert rules, ntfy client |
| `app/` | Android app (Kotlin, Jetpack Compose, min Android 8.0): hub service, watchdog, health, screens |
| `architecture/` | FINOS CALM architecture-as-code file and NETRAX's rule check |
| `aidlc-docs/` | AI-DLC workflow records: units of work, decisions, bolt logs |

## Build and test

Needs JDK 17+ and the Android SDK (platform 37.2). `ffmpeg` is needed for the video tests.

```sh
./gradlew :core:test           # 25 tests, including a simulated Tapo camera with drops and outages
./gradlew :app:assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:lintDebug
npx @finos/calm-cli validate -a architecture/netrax.architecture.json -u architecture/url-mapping.json
python3 architecture/check_rules.py
```

Release builds are signed with a stable NETRAX key (not in this repository) so updates install
over the previous version without losing recordings. Set `NETRAX_KEYSTORE_PROPS` to its
properties file.
