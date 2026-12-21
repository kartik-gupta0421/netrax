<p align="center">
  <img src="docs/images/banner.svg" alt="NETRAX: old phones in, home CCTV hub out" width="100%">
</p>

<p align="center">
  <img alt="Platform: Android 8.0+" src="https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin and Jetpack Compose" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Status: Phase 1 MVP" src="https://img.shields.io/badge/status-Phase%201%20MVP-4fd1c5">
  <img alt="License: PolyForm Noncommercial 1.0.0" src="https://img.shields.io/badge/license-PolyForm%20Noncommercial%201.0.0-orange">
  <img alt="Personal use only" src="https://img.shields.io/badge/use-personal%20%2F%20family%20only-lightgrey">
  <img alt="Built with code agents: Claude and ChatGPT" src="https://img.shields.io/badge/built%20with-Claude%20%2B%20ChatGPT-black">
</p>

# NETRAX

**NETRAX is a free, offline-first Android app that turns an old phone into a home CCTV
recorder (NVR).** The **hub** phone pulls video from IP cameras over the home Wi-Fi and records
it 24/7 to its own memory card, so footage survives even if a camera is stolen. It watches its
own health and alerts the family the moment backup stops. No subscriptions, no cloud storage,
no port forwarding.

> [!IMPORTANT]
> **Personal project, personal use.** NETRAX is built for one family's home and its own
> cameras and phones. It is not a product, is not offered as a service, and comes with no
> warranty or support. The source is shared under the
> [PolyForm Noncommercial License 1.0.0](LICENSE.md): you may read, run and adapt it for
> personal, non-commercial purposes, but not sell it or use it commercially. See [License](#license).

> [!NOTE]
> **Built with AI code agents.** Development relies heavily on AI code agents, mainly
> **Claude (Claude Code)** and **ChatGPT**, which plan, write code and tests, and review changes,
> with a person approving every step and testing on real phones.
> See [How it's built](#how-its-built).

## Contents

- [The problem](#the-problem)
- [The solution](#the-solution)
- [Ideation: how we got here](#ideation-how-we-got-here)
- [Architecture](#architecture)
- [What Phase 1 does](#what-phase-1-does)
- [Roadmap](#roadmap)
- [Set up the hub](#set-up-the-hub)
- [Build and test](#build-and-test)
- [How it's built](#how-its-built)
- [Privacy and security](#privacy-and-security)
- [License](#license)

## The problem

Our home has two **Tapo C320WS** outdoor cameras and a drawer of old Android phones. The
cameras are good, but home CCTV like this has real gaps:

| Problem | Why it matters |
|---|---|
| **The footage lives on the camera.** Each camera records to its own microSD card. | If someone takes or smashes the camera, the recording of them doing it goes with it. |
| **Off-device backup costs money.** Cloud recording (Tapo Care and similar) is a monthly subscription per camera. | We want 24/7 backup with no recurring cost. |
| **Nobody notices when recording stops.** A camera drops off Wi-Fi, a card fills up, a router reboots. | You find out only when you need the footage and it isn't there. |
| **Free NVR software needs a PC.** Frigate, motionEye, Shinobi and ZoneMinder all expect a PC or Raspberry Pi running 24/7. | That's extra hardware, power and maintenance for a family setup. |
| **Old phones go to waste.** Every family has a few, with good cameras, batteries and Wi-Fi. | They could be the recorder and extra cameras for free. |
| **Family safety needs more than motion alerts.** Our top wish is knowing if someone at home falls or hasn't moved for hours. | No free home tool does fall or no-movement detection, hub health, or phone-to-phone talk. |

## The solution

One Android app, three roles, all on phones we already own:

<p align="center">
  <img src="docs/images/home-setup.svg" alt="Two Tapo cameras stream over home Wi-Fi to the NETRAX hub phone, which records to its microSD card and sends anonymous alerts to family phones through ntfy" width="100%">
</p>

| Role | Device | What it does |
|---|---|---|
| **Hub** | One old phone, on a charger, indoors near the router, with a 256 GB+ card | Records every camera 24/7, cleans up storage, watches its own health, sends alerts. The only device that stores footage. |
| **Camera** *(Phase 2)* | 2 to 3 more old phones | Stream their camera and mic to the hub, which records them like the Tapo cameras. |
| **Viewer** *(Phase 2)* | Family phones | Live view, playback, alerts and talk, at home or away. |

Design rules that every feature has to keep:

- **Free.** No subscriptions, paid cloud or paid APIs. Only open-source code and free tiers that
  need no card (ntfy for alerts, Tailscale's free plan for remote view).
- **Offline-first.** Recording, retention, health checks and (later) face and fall detection
  all work with the internet down. Internet is only needed for alerts and viewing from away.
- **The hub is the source of truth.** Cameras are untrusted senders. If one is stolen, nothing is lost.
- **Private by default.** Video never leaves the house. Alerts say what happened and a camera
  number, never names, faces or pictures.
- **Survive neglect.** An old phone in a corner must keep recording for weeks without anyone
  touching it, and say so loudly when it can't.

## Ideation: how we got here

**1. Start from what we have.** Two Tapo C320WS cameras (they speak RTSP on port 554 and ONVIF
on port 2020, so their video can be read on the LAN without the Tapo cloud), a few old phones,
home Wi-Fi, and a budget of zero.

**2. Look for something that already does it.** We compared the free options before writing
any code:

| Option | Verdict |
|---|---|
| Frigate, motionEye, Shinobi, ZoneMinder | Good NVRs, but need a PC or Pi on 24/7. Frigate's face recognition needs an x86 CPU with AVX. |
| tinyCam PRO | The only Android app that records RTSP 24/7, but paid and closed source, with no fall detection or family health alerts. |
| Tapo Care | Paid per camera, and the footage sits in someone else's cloud. |
| IP Webcam-style apps | Turn a phone into a camera, but not into a recorder for other cameras. |

Nothing free covered **phone-as-recorder + health alerts + fall / no-movement detection +
phone-to-phone talk**, so we decided to build NETRAX, with a used mini PC running Frigate as the
fallback if the hub phone turns out too weak.

**3. Decide what matters most.** Backup that never *silently* stops is the reason the app
exists, so it comes first and is proven on the oldest hardware. Then reuse the same recorder for
phone cameras, then add on-device AI, and leave the nice-to-haves for last.

**4. Key decisions**, and why:

| Decision | Why |
|---|---|
| Copy the camera's H.264 straight into MP4, never re-encode | Keeps an old phone's CPU cool enough to run for months. |
| Own small RTSP client and own crash-safe MP4 writer | Android's `MediaMuxer` loses the whole file if the app dies before it closes; ours keeps a sidecar index and loses at most about a second. |
| Alerts through **ntfy** (free, open source), not Firebase | No accounts, no secrets in the app. A random 32-character topic shared by QR code. |
| "Hub silent" alert as an ntfy **scheduled message** the hub keeps postponing | If the hub is stolen, unplugged or crashed, it can't send an alert, so the alert is already waiting on the server and fires on its own. |
| Remote view through **Tailscale** free plan *(Phase 2)* | Works on mobile data without opening any port on the router. |
| Face and fall detection run **on the hub only** *(Phase 3)* | Faces and video of the family never leave the house. |
| Tapo audio left out in Phase 1 | Tapo sends G.711, which MP4 can't carry without transcoding. Planned later. |

## Architecture

### System overview

The hub is the centre. Cameras send video to it over the home LAN; family phones only ever talk
to the hub (or receive alerts), never to the cameras directly. Dashed parts arrive in later phases.

```mermaid
flowchart LR
    subgraph HOME["🏠 Home Wi-Fi (LAN only, no port forwarding)"]
        direction LR
        T1["📷 Tapo C320WS #1<br/>RTSP :554 stream1 / stream2"]
        T2["📷 Tapo C320WS #2<br/>RTSP :554 stream1 / stream2"]
        PC["📱 Old phone cameras<br/>(Phase 2)"]

        subgraph HUB["📱 NETRAX hub phone (on charger)"]
            direction TB
            SVC["Foreground service<br/>+ boot receiver<br/>+ 15-min watchdog"]
            REC["Camera recorders<br/>RTSP client → H.264 depacketizer<br/>→ 5-min MP4 segmenter"]
            SD[("microSD card<br/>MP4 segments + sidecar index")]
            RET["Retention<br/>keep 8% free · max 14 days<br/>oldest first · starred kept"]
            HEALTH["Hub health<br/>battery · temp · charger · storage"]
            RULES["Alert rules<br/>offline 2 min · recording failed<br/>card missing/full · hot · unplugged"]
            UI["Compose UI<br/>Home · Live · Recordings · Settings · Log"]
            AI["On-device AI (Phase 3)<br/>fall · no-movement · faces"]

            SVC --> REC
            REC --> SD
            RET --> SD
            REC -- status --> RULES
            HEALTH --> RULES
            SD --> UI
            REC -. low stream .-> AI
            AI -.-> RULES
        end
    end

    subgraph NET["☁️ Internet (free services only)"]
        NTFY["ntfy.sh<br/>random 32-char topic<br/>+ scheduled 'hub silent' msg"]
        TS["Tailscale free plan<br/>(Phase 2)"]
    end

    FAM["👨‍👩‍👧 Family phones<br/>ntfy app · NETRAX viewer (Phase 2)"]

    T1 -- "H.264 2K over RTSP" --> REC
    T2 -- "H.264 2K over RTSP" --> REC
    PC -. "RTSP (Phase 2)" .-> REC
    RULES -- "event + camera number only" --> NTFY
    SVC -- "re-arm heartbeat every 10 min" --> NTFY
    NTFY -- push --> FAM
    FAM -. "live view & playback" .-> TS
    TS -.-> UI
```

### Inside the recorder

Each camera gets its own recorder loop. It never decodes video, and it closes or repairs
segments so a crash or power cut loses at most a moment.

```mermaid
flowchart TD
    A([Hub starts recorder for camera N]) --> R["Repair any segment left open<br/>by a crash or power cut<br/>(sidecar index, cut torn last frame)"]
    R --> B["RTSP: OPTIONS → DESCRIBE<br/>(Digest login) → SETUP → PLAY<br/>TCP-interleaved"]
    B -->|wrong password| P["Report 'wrong password'<br/>retry once a minute<br/>(don't lock the account)"]
    P --> B
    B -->|connected| C["Read RTP packets<br/>→ rebuild H.264 frames"]
    C --> D{"Keyframe and<br/>segment ≥ 5 min?"}
    D -->|yes| E["Close segment cleanly<br/>open next MP4"]
    D -->|no| F["Append frame to MP4<br/>+ sidecar index"]
    E --> C
    F --> C
    C -->|Wi-Fi drop / camera reboot| G["Close open segment"]
    G --> H["Reconnect after 1, 2, 4, 8 s<br/>then every 8 s"]
    H --> B
    G -->|offline > 2 min| I["🔔 'Camera N offline'"]
```

### How alerts reach the family

```mermaid
sequenceDiagram
    autonumber
    participant Cam as Tapo camera
    participant Hub as NETRAX hub
    participant N as ntfy.sh
    participant Fam as Family phones

    Hub->>N: Schedule "hub silent" message (Delay 20m, id hub-heartbeat)
    loop every 10 minutes while the hub is alive
        Hub->>N: Replace scheduled message (push it 20 min out again)
    end
    Cam--xHub: Stream stops (unplugged, Wi-Fi drop)
    Note over Hub: Reconnecting… still down after 2 min
    Hub->>N: "Camera 2 offline" (no names, no images)
    N->>Fam: Push notification
    Cam->>Hub: Stream back
    Hub->>N: "Camera 2 back online"
    N->>Fam: Push notification
    Note over Hub: Hub phone switched off or stolen
    N->>Fam: Scheduled "hub not heard from" fires by itself
```

### Architecture as code

The same architecture is also written as a machine-checked
[FINOS CALM](https://calm.finos.org) model in
[`architecture/netrax.architecture.json`](architecture/netrax.architecture.json): nodes, links,
ports and controls. CI validates it on every change and fails if someone adds a paid or
unexpected external service, opens a port beyond RTSP 554 / ONVIF 2020, or weakens retention
and restart rules. See [architecture/README.md](architecture/README.md).

### Code layout

| Path | What |
|---|---|
| `core/` | Pure Kotlin, tested on the JVM: RTSP client, H.264 depacketizer, MP4 writer and crash repair, segmenter, recorder loop, retention, alert rules, ntfy client |
| `app/` | Android app (Kotlin, Jetpack Compose, min Android 8.0): hub service, watchdog, health, screens |
| `architecture/` | FINOS CALM architecture-as-code file and NETRAX's rule check |
| `aidlc-docs/` | AI-DLC workflow records: units of work, decisions, bolt logs |
| `docs/` | Setup guide and the images in this README |

## What Phase 1 does

**Status: Phase 1 (MVP), reliable backup.** Code and automated tests are done; the 48-hour
on-phone gate test is next. Details: [Phase 1 unit of work](aidlc-docs/inception/phase-1-unit.md).

- Records both Tapo C320WS cameras (RTSP `stream1`, 2560×1440 H.264) in 5-minute MP4 segments,
  copied straight from the camera with no re-encoding, so an old phone stays cool.
- Reconnects within seconds after a Wi-Fi drop or camera reboot, and closes each segment cleanly.
- Survives crashes and power cuts: every segment has a small sidecar index, and an unfinished
  segment is repaired on the next start instead of being lost.
- Cleans up storage: keeps 8% of the card free, deletes the oldest footage first, deletes
  footage older than 14 days, never touches starred recordings.
- Watches the hub phone: battery, temperature, charger, storage.
- Alerts the family through the free [ntfy](https://ntfy.sh) app: camera offline over 2 minutes,
  recording failed, card missing or full, phone hot, unplugged or draining, and **hub silent**.
- Restarts itself: foreground service, start on boot, WorkManager watchdog every 15 minutes.
- Live view (on home Wi-Fi) and playback with a 24-hour coverage bar per camera.

## Roadmap

<p align="center">
  <img src="docs/images/roadmap.svg" alt="Roadmap: Phase 1 reliable backup, Phase 2 phone cameras and remote view, Phase 3 on-device AI, Phase 4 talk and greeter" width="100%">
</p>

| Phase | Scope | Gate to pass on real phones |
|---|---|---|
| **1. Reliable backup** *(built)* | 24/7 Tapo recording, retention, hub health, backup-stopped alerts, live view and playback on the hub | 48 h unattended with gaps under 10 s per reconnect; unplugged camera alerts within 3 min |
| **2. Phone cameras + remote** | Old phones as cameras (CameraX + hardware encoder), viewer mode, app lock and roles, Tailscale remote view, ONVIF discovery | Phone cameras recorded 24/7 alongside the Tapos; remote view on mobile data |
| **3. On-device AI** | No-movement alert, fall detection (MediaPipe pose), offline face recognition, event timeline | A staged fall raises an alert within 90 s; lying on a marked sofa doesn't |
| **4. Talk and greeter** | Phone-to-phone two-way talk, AI greeter that asks visitors and summarises (never acts) | Clear speech both ways on home Wi-Fi |

Never planned: talking through the Tapo speakers, paid cloud, or anything that needs a card on file.

## Set up the hub

Short version: create a **Camera Account** on each Tapo camera, give each a fixed IP, put a
256 GB+ High Endurance card in the hub phone, install the APK, add the cameras by IP, and scan
the alert QR code with the ntfy app on every family phone.

Full steps, including the battery-saver settings that stop Android killing the recorder, are in
[docs/SETUP.md](docs/SETUP.md).

## Build and test

Needs JDK 17+ and the Android SDK (platform 37.2). `ffmpeg` is needed for the video tests.

```sh
./gradlew :core:test           # 25 tests, including a simulated Tapo camera with drops and outages
./gradlew :app:assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:lintDebug
npx @finos/calm-cli validate -a architecture/netrax.architecture.json -u architecture/url-mapping.json
python3 architecture/check_rules.py
```

GitHub Actions runs all of the above on every push and pull request.

Release builds are signed with a stable NETRAX key (not in this repository) so updates install
over the previous version without losing recordings. Set `NETRAX_KEYSTORE_PROPS` to its
properties file.

## How it's built

NETRAX is developed **AI-first**: most of the planning, code, tests and documentation are written
by AI code agents, mainly **[Claude](https://claude.ai) (Claude Code)** and **[ChatGPT](https://chatgpt.com)**.
A person stays in charge: they set the goals, answer the agents' questions, approve each plan
before code is written, review the changes, and test every phase on the real phones.

The working method is AWS's **[AI-DLC](https://github.com/awslabs/aidlc-workflows)**
(AI-Driven Development Life Cycle):

```mermaid
flowchart LR
    I["Inception<br/>goals → stories<br/>→ pass criteria"] -->|person approves| C["Construction<br/>short 'bolts':<br/>agent writes code + tests"]
    C -->|CI: tests · lint · CALM| R["Review + test<br/>on real phones"]
    R -->|gate passes| O["Operations<br/>release · crash logs<br/>fix-and-ship"]
    R -->|gate fails| C
    O -->|next phase| I
```

- **Shared memory for agents.** Decisions, units of work and bolt logs live in
  [`aidlc-docs/`](aidlc-docs/), so every agent session starts from the same facts
  ([`aidlc-state.md`](aidlc-docs/aidlc-state.md) is read first).
- **Guard rails in CI.** Tests, Android lint and the CALM rule check run on every change, so an
  agent can't quietly add a paid service, open a port or break recording.
- **Real-world gates.** Nothing moves to the next phase until it passes on the actual hardware.

Because the code is AI-assisted, treat it like any other unaudited personal project: read it
before you trust it with anything important.

## Privacy and security

- Video and recordings stay on the hub's card, inside the home network.
- Tapo RTSP is used on the LAN only; no router ports are opened.
- Camera passwords are stored encrypted on the hub (Android Keystore).
- Alerts carry only an event and a camera number. The ntfy topic is random and shared only by QR
  code; anyone who has it can read alerts, so keep it private.
- Later phases add app lock with Admin and Viewer roles, encrypted links between phones, and
  face data that never leaves the hub.

NETRAX is a home safety aid, not a certified security or medical system. Keep the Tapo cameras'
own microSD recording on as a second copy.

## License

NETRAX is **source-available for personal, non-commercial use** under the
**[PolyForm Noncommercial License 1.0.0](LICENSE.md)**
([official text](https://polyformproject.org/licenses/noncommercial/1.0.0)).

- ✅ Read, build, run and modify it for yourself, your family and your home.
- ✅ Share it, or your changes, with the license and its `Required Notice` line included.
- ❌ Sell it, ship it in a product, or run it as a paid service.

This is not an OSI "open source" license, on purpose: NETRAX is a personal project. Third-party
tools and services it uses (ntfy, Tailscale, the Tapo cameras' firmware, Android libraries) are
covered by their own licenses and terms. Tapo and TP-Link are trademarks of their owners;
NETRAX is not affiliated with them.
