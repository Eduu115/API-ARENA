#!/usr/bin/env bash
# Refuse to deploy when Compose would have to recreate a network.
#
# `docker compose up` recreates a network whose subnet (or `internal` flag)
# changed. It cannot remove a network while anything is attached, and
# nginx-proxy joins apiarena-network from another project. On 2026-12-03 that
# half-failed attempt left every container without a network: 502 for ~3 min.
#
# This runs before build and up, so a mismatch stops the deploy before anything
# has been touched. Apply the change by hand first:
# docs/runbooks/network-subnet-change.md
#
# Only networks that a service actually uses are checked: Compose never creates
# or recreates the others. External networks are not ours to change.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

checker="$(cat <<'PY'
import json, subprocess, sys

cfg = json.load(sys.stdin)
declared = cfg.get("networks") or {}
used = set()
for svc in (cfg.get("services") or {}).values():
    nets = svc.get("networks")
    if svc.get("network_mode"):
        continue
    used.update(nets.keys() if nets else ["default"])

failed = False
for key in sorted(used):
    net = declared.get(key) or {}
    if net.get("external"):
        continue
    name = net.get("name") or cfg["name"] + "_" + key
    want_subnets = sorted(c["subnet"] for c in ((net.get("ipam") or {}).get("config") or []) if c.get("subnet"))
    want_internal = bool(net.get("internal", False))

    r = subprocess.run(["docker", "network", "inspect", name], capture_output=True, text=True)
    if r.returncode != 0:
        print(f"ok: {name} does not exist yet; compose will create it")
        continue
    live = json.loads(r.stdout)[0]
    have_subnets = sorted(c["Subnet"] for c in ((live.get("IPAM") or {}).get("Config") or []) if c.get("Subnet"))
    have_internal = bool(live.get("Internal", False))

    problems = []
    if want_subnets and want_subnets != have_subnets:
        problems.append(f"subnet {have_subnets} -> {want_subnets}")
    if want_internal != have_internal:
        problems.append(f"internal {have_internal} -> {want_internal}")
    if not problems:
        print(f"ok: {name} {have_subnets or '(default ipam)'}")
        continue

    failed = True
    attached = sorted(c.get("Name", "?") for c in (live.get("Containers") or {}).values())
    print(f"FAIL: {name} would be recreated ({'; '.join(problems)}).", file=sys.stderr)
    print(f"      attached: {', '.join(attached) or 'nothing'}", file=sys.stderr)

if failed:
    print("Nothing has been touched. Migrate the network by hand first "
          "(docs/runbooks/network-subnet-change.md), then re-run the deploy.", file=sys.stderr)
    sys.exit(1)
PY
)"
docker compose config --format json | python3 -c "$checker"
