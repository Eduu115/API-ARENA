// Load profiles, lightest first. Always run them in this order and stop at the first
// one that trips a threshold: this is production on a shared 16 GB host.
//
// 30 VUs is the reference "one class at once"; real traffic today is far below that.
export const PROFILES = {
  // One visitor: checks that every request in the flow answers 200.
  smoke: [
    { duration: '5s', target: 1 },
    { duration: '2m', target: 1 },
  ],

  // One class browsing for 10 minutes.
  load: [
    { duration: '2m', target: 30 },
    { duration: '10m', target: 30 },
    { duration: '1m', target: 0 },
  ],

  // Step up until something gives. The abort thresholds end it early if it breaks.
  stress: [
    { duration: '2m', target: 50 },
    { duration: '3m', target: 50 },
    { duration: '2m', target: 100 },
    { duration: '3m', target: 100 },
    { duration: '2m', target: 200 },
    { duration: '3m', target: 200 },
    { duration: '2m', target: 300 },
    { duration: '3m', target: 300 },
    { duration: '1m', target: 0 },
  ],

  // The whole class clicks the link at the same time.
  spike: [
    { duration: '10s', target: 100 },
    { duration: '2m', target: 100 },
    { duration: '10s', target: 0 },
  ],

  // Moderate load for an hour: catches heap growth in the 768 MB JVMs.
  soak: [
    { duration: '2m', target: 30 },
    { duration: '60m', target: 30 },
    { duration: '1m', target: 0 },
  ],
};

// Open-model profiles: a fixed number of new visits per second, no think time, whatever
// the app answers. A visit is the whole anonymous flow, about 10-11 requests, so 10
// visits/s is ~100 req/s. Each step ramps for 1 min and holds for 2 min; the script tags
// every request with its step and aborts at the first step that degrades.
export const RATE_PROFILES = {
  // Where does it break? ~100 -> 250 -> 500 -> 1000 -> 1500 -> 2000 req/s.
  breakpoint: [10, 25, 50, 100, 150, 200],
};

export const STEP_RAMP_S = 60;
export const STEP_HOLD_S = 120;

// STEPS=n keeps only the first n steps (STEPS=1 checks the wiring at ~100 req/s).
export function rateStepsFor(name, steps) {
  const all = RATE_PROFILES[name];
  return steps > 0 ? all.slice(0, steps) : all;
}

export function rateStages(rates) {
  const stages = [];
  for (const rate of rates) {
    stages.push({ duration: `${STEP_RAMP_S}s`, target: rate });
    stages.push({ duration: `${STEP_HOLD_S}s`, target: rate });
  }
  stages.push({ duration: '30s', target: 0 });
  return stages;
}

// 1-based step for a moment of the scenario; the final ramp down counts as the last step.
export function stepAt(elapsedMs, count) {
  const step = Math.floor(elapsedMs / 1000 / (STEP_RAMP_S + STEP_HOLD_S)) + 1;
  return Math.min(Math.max(step, 1), count);
}

export function stagesFor(name) {
  const stages = PROFILES[name];
  if (!stages) {
    throw new Error(`unknown PROFILE "${name}", use one of: ${Object.keys(PROFILES).join(', ')}`);
  }
  return stages;
}
