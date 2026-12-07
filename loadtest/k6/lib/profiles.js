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

export function stagesFor(name) {
  const stages = PROFILES[name];
  if (!stages) {
    throw new Error(`unknown PROFILE "${name}", use one of: ${Object.keys(PROFILES).join(', ')}`);
  }
  return stages;
}
