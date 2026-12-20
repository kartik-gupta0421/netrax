#!/usr/bin/env python3
"""NETRAX's own architecture rules, checked in CI next to `calm validate`.

Fails if the CALM file adds an external service other than the allowed free ones,
marks anything as paid, or opens a LAN port outside the allowed list.
"""
import json
import sys

path = sys.argv[1] if len(sys.argv) > 1 else "architecture/netrax.architecture.json"
arch = json.load(open(path))
rules = arch["metadata"]["rules"]
allowed_ext = set(rules["allowed-external-services"])
allowed_ports = set(rules["allowed-lan-ports"])
errors = []

for node in arch["nodes"]:
    meta = node.get("metadata", {})
    if meta.get("external") and node["unique-id"] not in allowed_ext:
        errors.append(f"external service not allowed: {node['unique-id']}")
    if meta.get("cost", "free") != "free":
        errors.append(f"paid service: {node['unique-id']}")
    for itf in node.get("interfaces", []):
        port = itf.get("port")
        if port is not None and port not in allowed_ports:
            errors.append(f"port {port} on {node['unique-id']} is not in the allowed list")

for rel in arch["relationships"]:
    if rel.get("protocol") == "HTTP":
        errors.append(f"plain HTTP on {rel['unique-id']}: use HTTPS")

if errors:
    print("NETRAX architecture rules failed:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print(f"NETRAX architecture rules passed ({len(arch['nodes'])} nodes, {len(arch['relationships'])} relationships)")
