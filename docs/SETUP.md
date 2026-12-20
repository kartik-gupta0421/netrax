# Setting up the NETRAX hub (Phase 1)

## 1. Prepare each Tapo camera (once)

1. In the Tapo app: open the camera, tap the gear icon, **Advanced Settings**, **Camera Account**.
   Create a username and password. Avoid special characters in the password; TP-Link lists
   them as a common cause of RTSP login failures.
2. Keep **microSD recording on** and **Tapo Care off**. The camera can only run two of these
   three at once: Tapo Care, microSD recording, NVR/ONVIF access.
3. Set video quality to **Best Quality**.
4. In your router, give each camera a **fixed IP** (DHCP reservation). Note the two IPs.

## 2. Prepare the hub phone

1. Insert the memory card (256 GB or more, "High Endurance" type). Format it as portable storage.
2. Keep it on a charger, indoors, near the router, out of the sun, with its case off.
3. Install NETRAX (the APK). Allow notifications when asked.
4. On the home screen, tap **Allow** on the battery banner so Android doesn't stop recording.
   Some brands (Xiaomi, Oppo, Vivo, Samsung, Huawei) have their own extra battery saver: also set
   NETRAX to "No restrictions" / "Autostart on" in the phone's battery settings.

## 3. Add the cameras

Tap **Add camera**, enter the camera IP, the Camera Account username and password, and tap
**Test connection**. It should say `Connected. H.264 2560×1440`. Save, repeat for the second
camera, then tap **Start recording**.

## 4. Set up family alerts

1. Each family member installs **ntfy** (free, Play Store or F-Droid).
2. On the hub: **Settings**, scan the QR code with the phone's camera (or in ntfy tap **+** and
   type the topic shown under the code; server `ntfy.sh`).
3. Tap **Send test alert**. Everyone should get it.

Keep the QR code private: anyone who has the topic can read NETRAX alerts. Alerts contain only
what happened and a camera number, never names or pictures.

## 5. Phase 1 acceptance test (the gate)

- Leave the hub recording, untouched, for **48 hours**. Then check each camera's Recordings
  screen: the 24-hour bar should be full, and "Footage saved" should show no gaps longer than
  a few seconds.
- Unplug one camera. Within **3 minutes** every family phone should get "Camera N offline".
  Plug it back: "Camera N back online".
- Pull the hub's charger: "hub phone unplugged" after 5 minutes.
- Switch the hub phone off: "hub not heard from" within about 20 minutes.

## Things to know

- Recordings live in NETRAX's own folder on the card. **Uninstalling NETRAX deletes them.**
  Install updates over the existing app; don't uninstall first.
- Recordings are video only in Phase 1 (the Tapo audio is G.711, which MP4 can't carry without
  conversion; audio is planned).
- Each Tapo camera still keeps its own microSD copy, so there are two copies of everything.
