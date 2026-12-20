# Architecture as code (FINOS CALM)

`netrax.architecture.json` describes NETRAX in [CALM](https://calm.finos.org) 1.3: nodes (hub,
cameras, family phones, ntfy, Tailscale), how they connect, and the controls they must keep.
CI validates it, so the free, offline and private rules are checked on every change.

## Rules

- **Free only.** The only external services are ntfy and Tailscale, on free tiers. A node with
  `"external": true` that isn't one of those, or any node with a cost, fails `check_rules.py`.
- **No port forwarding.** Nothing on the home LAN is reachable from the internet; camera ports
  allowed on the LAN are RTSP 554 and ONVIF 2020 only.
- **Private alerts.** Alerts carry an event and a camera number, never names, faces or images.
- **Retention and self-restart** are hub controls with machine-checked limits
  (`controls/*.requirement.json`): for example `min-free-percent` must stay at 5 or more.

## Check locally

```sh
npx @finos/calm-cli validate -a architecture/netrax.architecture.json -u architecture/url-mapping.json --strict
python3 architecture/check_rules.py
```

The `https://netrax.local/...` requirement URLs are mapped to the local `controls/` files by
`url-mapping.json`; nothing is fetched from the internet.
