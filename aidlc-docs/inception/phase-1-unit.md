# Unit 1: Phase 1, reliable backup (MVP)

Goal: a hub phone records both Tapo C320WS cameras 24/7, cleans up its own storage, and
alerts the family when backup stops. Everything else builds on this.

**Gate 1 (on the real phones):** 48 hours unattended with gaps under 10 s per reconnect,
and unplugging a camera raises an alert within 3 minutes, at home or away.

## Stories and pass criteria

### Recording
1. **As the family, we want both cameras recorded continuously**, so footage survives if a camera is taken.
   - Pass: `stream1` of each camera is written as MP4 segments of about 5 minutes, each starting on a keyframe, playable on its own.
   - Pass: no re-encoding (CPU stays low on an old phone).
   - Automated: `CameraRecorderTest`, `Mp4WriterTest`.
2. **Recording recovers by itself** after Wi-Fi drops, router or camera reboots.
   - Pass: reconnect attempts at 1, 2, 4, 8 s, then every 8 s; the open segment is closed cleanly first.
   - Pass: in the simulated test a dropped connection is recording again in under 5 s.
   - Pass: a wrong camera password is reported as such and retried only once a minute (so the camera doesn't lock the account).
3. **A crash or power cut loses at most a moment of video.**
   - Pass: an unfinished segment is repaired on the next start; a torn last frame is cut off.
   - Automated: `repairs a segment left open by a crash`.

### Retention <a id="retention"></a>
4. **Storage never fills up.**
   - Pass: at least 8% of the card stays free; oldest footage (across cameras) is deleted first.
   - Pass: footage older than the age limit (default 14 days) is deleted even if space remains.
   - Pass: starred recordings and the segment being written are never deleted.
   - Pass: if cleanup can't free enough space, the family is alerted.
   - Automated: `RetentionTest`.
5. **We can see how much footage we have.** Per camera: days saved, gaps in the last 24 hours, a 24-hour bar per day; for the card: estimated days it holds at the measured rate.

### Always on <a id="always-on"></a>
6. **The hub keeps running without anyone touching it.**
   - Pass: foreground service with wake and Wi-Fi locks; restarts after reboot, app update, process death (WorkManager watchdog every 15 min).
   - Pass: the app asks for the battery-optimisation exemption and explains brand-specific battery savers.

### Health and alerts
7. **The family hears when backup stops.**
   - Camera offline for 2 minutes (or never connected), once, and "back online" when it returns.
   - Recording failing for 1 minute (storage problem), card missing, storage full after cleanup.
   - Hub phone: battery at 45°C or more (clears under 42°C), unplugged for 5 minutes, battery falling 5 points in an hour while on charger.
   - Hub silent: no check-in for 20 minutes (phone off, stolen, crashed, offline).
   - Alerts that can't be sent are queued and retried.
   - Messages contain no names, faces or pictures.
   - Automated: `AlertsTest`.

### Live view
8. **We can look at the cameras on the hub** on home Wi-Fi: grid of all cameras (low stream), full screen with a high-quality toggle, and playback of any recording.

## Out of scope for this unit
Phone cameras, viewer mode on family phones, Tailscale remote view, app lock and roles,
ONVIF discovery (add by IP for now), audio recording, recording encryption at rest.
