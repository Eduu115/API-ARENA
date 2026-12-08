# Load tests (k6)

Read-only load tests against **production**. The host is shared (16 GB, Nextcloud and
other sites live there too), so the rules are:

- **Lightest first**: `smoke` → `load` → `spike` → `stress` → `soak`. Stop at the first
  profile that trips a threshold and look at why before going further.
- **Only `loadtest/run.sh`**: it caps k6 (1 GB, 2 CPUs) and runs a watchdog that stops it
  if host available memory drops under 1.5 GB (`MIN_AVAILABLE_MB`) or any `apiarena-*`
  container restarts or is OOM-killed.
- **The script aborts by itself** past 5% failed requests or an API p95 over 2 s.
- **No writes.** `k6/anonymous.js` only does GETs that don't touch the database. Logged-in
  flows and submissions (sandbox) are out of scope for now.

## Run

```bash
loadtest/run.sh smoke              # 1 visitor, 2 min: every request answers 200
loadtest/run.sh load               # 30 visitors (one class), 10 min
loadtest/run.sh spike              # 0 -> 100 in 10 s
loadtest/run.sh stress             # 50 -> 100 -> 200 -> 300
loadtest/run.sh soak               # 30 visitors for 1 h (heap growth)
STEPS=1 loadtest/run.sh breakpoint # wiring check: one step, ~100 req/s
loadtest/run.sh breakpoint         # ~100 -> 2000 req/s, no pauses, stops where it breaks
loadtest/run.sh smoke edge         # same flow through https://apiarena.net
```

Profiles live in `k6/lib/profiles.js`.

### Breakpoint

The other profiles are a closed model: N visitors who pause between clicks, so the
load depends on how fast the app answers. `breakpoint` is an open model: a fixed number
of new visits per second (each visit is the whole flow, ~10-11 requests) with no pauses,
in steps of 10, 25, 50, 100, 150 and 200 visits/s (1 min ramp + 2 min hold each).

- Every request carries its `step` tag, and each step has its own abort thresholds:
  more than 5% errors or an API p95 over **1 s** in that step stops the run. The global
  thresholds are cumulative, so on their own they would react late.
- One `X-Real-IP` per visit instead of per VU: a VU without pauses would go over the
  40 r/s per-IP limit by itself and we would be measuring the limiter.
- At most 500 VUs. Past that k6 reports `dropped_iterations` instead of growing: the
  app is already saturated.
- k6 runs on the same host (2 CPUs), so near the top it competes with the app for CPU.
  Read the last steps with that in mind.
- Run it only after `stress` has passed, and only after a `STEPS=1` check.

## Targets

| Target | Path | Measures |
|---|---|---|
| `internal` (default) | k6 on `apiarena-network` → `apiarena-frontend` | The app. Each VU sends its own `X-Real-IP` (198.18.0.0/15, RFC 2544), which the frontend trusts from that network, so VUs count as different visitors. |
| `edge` | `https://apiarena.net` → router → NPM → frontend | TLS and NPM. From home every VU shares one address, so the 40 r/s per-IP `api_edge` limit is the ceiling: expect 429s above it. |

`internal` skips NPM and TLS; `edge` can't go past one client's limit. Together they
cover both.

## Results

`loadtest/results/<timestamp>-<target>-<profile>/` (git-ignored):

- `report.html`: k6 web dashboard export (graphs over time).
- `summary.json`, `k6.log`: end-of-test numbers.
- `docker-stats.log`, `host-memory.log`: CPU/RAM per container and host memory during
  the run. Grafana (Prometheus JVM metrics) covers the same window in more detail.
- `aborted.txt`: only if the watchdog stopped the run, with the reason.
