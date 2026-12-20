# Bolt 1 log (2026-12-20)

Built unit 1 (Phase 1) code and its automated tests.

## Done
- `core`: RTSP client (Basic/Digest, TCP interleaved, keep-alive), H.264 RTP depacketizer
  (single NAL, STAP-A, FU-A, loss handling, 32-bit timestamp wraparound), SPS parser,
  MP4 writer with crash-safe sidecar index and repair, segmenter, recorder loop with backoff,
  retention policy, coverage and capacity estimate, health rules, alert engine, ntfy client,
  queued alert dispatcher and dead-man heartbeat.
- `app`: hub foreground service, boot receiver, watchdog, storage picker (memory card first),
  health reader, encrypted camera passwords (Android Keystore), Compose screens (home status,
  add/edit camera with connection test, live grid, recordings with day bar and stars,
  settings with ntfy QR and test alert, activity log).
- `architecture`: CALM 1.3 file, control requirement schemas, rule check.
- CI: core tests, lint, debug APK, CALM validation.

## Test results
- 25 JVM tests pass, including a real-time simulated Tapo camera (Digest login, FU-A,
  timestamps near wraparound) with a dropped connection and a 6-second outage; every segment
  decodes cleanly in ffmpeg.
- Android lint passes; debug and release APKs build.

## Not yet verified (needs the real hardware)
- Real C320WS: login, SDP, GOP length (affects how fast recording resumes after a drop), bitrate.
- 48-hour unattended run on the actual hub phone, and the brand's battery saver behaviour.
- ntfy delivery from the phone to family phones.
