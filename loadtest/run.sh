#!/usr/bin/env bash
# Runs a k6 load test against production with resource limits and a host watchdog.
#
#   loadtest/run.sh <profile> [internal|edge]
#
#   profile   smoke | load | stress | spike | soak | breakpoint  (loadtest/k6/lib/profiles.js)
#   internal  (default) k6 joins apiarena-network and hits the frontend directly, one
#             X-Real-IP per VU: measures the app as N different visitors would load it.
#   edge      https://apiarena.net through the router and NPM. From the house all VUs
#             share one address, so the 40r/s per-IP limit is the ceiling: use it to
#             check TLS/NPM and that limit, not capacity.
#
# The watchdog stops k6 if the host drops under MIN_AVAILABLE_MB of available memory
# or any apiarena-* container restarts or gets OOM-killed. k6 has its own abort
# thresholds (errors > 5%, API p95 > 2s) in the script.
#
# Results land in loadtest/results/<timestamp>-<target>-<profile>/ (git-ignored):
# k6 output, an HTML report, docker stats and host memory samples.
set -euo pipefail

profile="${1:?usage: loadtest/run.sh <smoke|load|stress|spike|soak|breakpoint> [internal|edge]}"
target="${2:-internal}"
K6_IMAGE="${K6_IMAGE:-grafana/k6:2.4.0}"
MIN_AVAILABLE_MB="${MIN_AVAILABLE_MB:-1536}"
NAME=apiarena-k6

here="$(cd "$(dirname "$0")" && pwd)"
out="$here/results/$(date +%Y%m%d-%H%M%S)-$target-$profile"
mkdir -p "$out"

case "$target" in
  internal)
    net=(--network api-arena_apiarena-network)
    base=http://apiarena-frontend
    per_vu_ip=1
    ;;
  edge)
    net=()
    base=https://apiarena.net
    per_vu_ip=0
    ;;
  *)
    echo "unknown target: $target (internal|edge)" >&2
    exit 2
    ;;
esac

if docker ps -a --format '{{.Names}}' | grep -qx "$NAME"; then
  echo "a container named $NAME already exists: another test running?" >&2
  exit 1
fi

containers() { docker ps -a --filter name=apiarena- --format '{{.Names}}' | grep -vx "$NAME"; }
state() { docker inspect -f '{{.Name}} {{.RestartCount}} {{.State.OOMKilled}} {{.State.Running}}' $(containers) | sort; }
available_mb() { awk '/^MemAvailable:/ {print int($2 / 1024)}' /proc/meminfo; }

baseline="$(state)"
echo "$baseline" > "$out/containers-before.txt"
echo "profile=$profile target=$target base=$base image=$K6_IMAGE min_available=${MIN_AVAILABLE_MB}MB" | tee "$out/run.txt"

watchdog() {
  local n=0
  while docker ps --format '{{.Names}}' | grep -qx "$NAME"; do
    local mb now
    mb="$(available_mb)"
    echo "$(date +%T) available_mb=$mb" >> "$out/host-memory.log"
    if (( n % 6 == 0 )); then
      { date +%T; docker stats --no-stream --format '{{.Name}} {{.CPUPerc}} {{.MemUsage}}' $(containers) "$NAME"; } >> "$out/docker-stats.log" 2>/dev/null || true
    fi
    now="$(state)"
    if (( mb < MIN_AVAILABLE_MB )); then
      echo "WATCHDOG: host available memory ${mb}MB < ${MIN_AVAILABLE_MB}MB, stopping k6" | tee -a "$out/aborted.txt"
      docker stop -t 10 "$NAME" >/dev/null 2>&1 || true
      break
    fi
    if [[ "$now" != "$baseline" ]]; then
      { echo "WATCHDOG: a container restarted, was OOM-killed or stopped, stopping k6"; diff <(echo "$baseline") <(echo "$now"); } | tee -a "$out/aborted.txt"
      docker stop -t 10 "$NAME" >/dev/null 2>&1 || true
      break
    fi
    n=$((n + 1))
    sleep 5
  done
}

# Start detached so the watchdog can see the container, then follow its output.
docker run -d --name "$NAME" \
  --memory 1g --memory-swap 1g --cpus 2 --pids-limit 512 \
  --health-cmd 'wget -q -O /dev/null http://127.0.0.1:5665/ || exit 1' --health-interval 15s --health-start-period 20s \
  -u "$(id -u):$(id -g)" \
  "${net[@]}" \
  -v "$here/k6:/scripts:ro" -v "$out:/out" \
  -e PROFILE="$profile" -e BASE_URL="$base" -e PER_VU_IP="$per_vu_ip" -e STEPS="${STEPS:-0}" \
  -e K6_WEB_DASHBOARD=true -e K6_WEB_DASHBOARD_EXPORT=/out/report.html \
  "$K6_IMAGE" run --summary-export /out/summary.json /scripts/anonymous.js >/dev/null

watchdog &
wd=$!
docker logs -f "$NAME" 2>&1 | tee "$out/k6.log"
code="$(docker wait "$NAME")"
wait "$wd" 2>/dev/null || true
docker rm "$NAME" >/dev/null
state > "$out/containers-after.txt"

echo "k6 exit code: $code (99 = an abort threshold was crossed)" | tee -a "$out/run.txt"
echo "results: $out"
exit "$code"
