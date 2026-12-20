# AI-DLC state

Workflow: [AWS AI-DLC](https://github.com/awslabs/aidlc-workflows) (Inception, Construction, Operations),
built with Claude Code. Every AI session reads this file first.

| Phase | Status |
|---|---|
| Inception | Done. The plan doc is the requirements and architecture output: https://claude.ai/artifact/AnuVsYWJso3nApgxu2ixV2 |
| Construction, unit 1 (Phase 1: reliable backup) | Bolt 1 done: code and automated tests. **Waiting on harsh: on-phone gate test (48 h unattended, alert within 3 min).** |
| Construction, unit 2 (Phase 2: phone cameras + remote) | Not started. Starts after gate 1 passes. |
| Operations | Release checklist and crash-log loop start with the first install on the hub phone. |

## Decisions (from harsh, 2026-12-20)

- Kotlin + Jetpack Compose, minimum Android 8.0 (API 26). One APK, role chosen at first launch (hub only in Phase 1).
- No paid services. Alerts via ntfy (public ntfy.sh, random topic shared by QR), not Firebase.
- Hub records to its microSD card (256 GB+ High Endurance).
- 3 to 4 family members; one Admin (default harsh).
- Talk only between phones, never through Tapo speakers. Face recognition offline only.
- Code lives in a private GitHub repository.

## Decisions made during construction (bolt 1), for review

- **Own RTSP client instead of a library.** The common Android RTSP recorder libraries are on
  JitPack or tied to playback; a 400-line client does exactly what recording needs (TCP
  interleaved, Digest login, H.264) and is tested against a simulated Tapo camera.
- **Own MP4 writer instead of MediaMuxer.** MediaMuxer loses the whole file if the app dies
  before `stop()`. Our writer keeps a sidecar index so a crash loses at most about a second.
  It is pure Kotlin, so it is tested on the JVM with ffprobe.
- **Video only in Phase 1.** Tapo audio is G.711 A-law, which MP4 can't hold without transcoding.
- **Hub-silent alert in Phase 1** via an ntfy scheduled message the hub keeps replacing
  (`/<topic>/hub-heartbeat`, `Delay: 20m`, re-armed every 10 min, about 144 messages a day).
  The plan had this in Phase 2 via family phones; this version needs no extra app.
- **Alerts name cameras by number** ("Camera 2 offline"), following the plan's no-names rule.
- **Recordings in the app's own folder on the card** (no storage permission on any Android
  version). Trade-off: uninstalling deletes them. Setup guide warns about it.
- **Foreground service type `specialUse`**, because `dataSync` and `mediaProcessing` have time
  limits on Android 15 and can't start at boot.
