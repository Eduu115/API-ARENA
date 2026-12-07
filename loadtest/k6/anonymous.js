// Anonymous visitor, read only: landing page, challenge catalogue, a challenge, the
// leaderboard, a public profile, roadmap, news and changelog. Nothing here writes to the database.
//
//   PROFILE    smoke | load | stress | spike | soak   (lib/profiles.js)
//   BASE_URL   https://apiarena.net (edge, through NPM) or http://apiarena-frontend
//   PER_VU_IP  1 = send X-Real-IP 198.18.x.y per VU. The frontend only trusts it from
//              apiarena-network, so it has effect only with BASE_URL=http://apiarena-frontend.
//              Without it every VU is one client and the 40r/s per-IP limit is the ceiling.
//
// Run it with loadtest/run.sh, which adds the resource limits and the host watchdog.
import http from 'k6/http';
import { check, group, sleep } from 'k6';
import exec from 'k6/execution';
import { stagesFor } from './lib/profiles.js';

const BASE_URL = (__ENV.BASE_URL || 'https://apiarena.net').replace(/\/$/, '');
const PROFILE = __ENV.PROFILE || 'smoke';
const PER_VU_IP = __ENV.PER_VU_IP === '1';
const LOCALES = ['es', 'en'];

export const options = {
  scenarios: {
    visitors: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: stagesFor(PROFILE),
      gracefulRampDown: '30s',
    },
  },
  // Abort criteria: past these the test stops by itself (after 30s, to skip warm-up noise).
  thresholds: {
    http_req_failed: [{ threshold: 'rate<0.05', abortOnFail: true, delayAbortEval: '30s' }],
    'http_req_duration{kind:api}': [
      { threshold: 'p(95)<2000', abortOnFail: true, delayAbortEval: '30s' },
    ],
    'http_req_duration{kind:static}': ['p(95)<1000'],
    checks: ['rate>0.95'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  userAgent: 'apiarena-k6-loadtest',
  insecureSkipTLSVerify: false,
};

function headers() {
  if (!PER_VU_IP) return {};
  // 198.18.0.0/15 is reserved for benchmarks (RFC 2544): never a real visitor.
  const id = exec.vu.idInTest;
  return { 'X-Real-IP': `198.18.${(id >> 8) & 255}.${id & 255}` };
}

function get(path, name, kind = 'api') {
  const res = http.get(`${BASE_URL}${path}`, { headers: headers(), tags: { name, kind } });
  check(res, { [`${name} 200`]: (r) => r.status === 200 });
  return res;
}

function json(res) {
  try {
    return res.json();
  } catch (e) {
    return null;
  }
}

function pick(list) {
  return list[Math.floor(Math.random() * list.length)];
}

function think(min, max) {
  sleep(min + Math.random() * (max - min));
}

// Data the visitors click on, read once: assets of the current build, challenge slugs
// and leaderboard user ids. Nothing is hardcoded, so it follows production.
export function setup() {
  const index = http.get(`${BASE_URL}/`, { headers: headers() });
  if (index.status !== 200) {
    throw new Error(`GET / answered ${index.status}; not starting`);
  }
  const assets = [...new Set(index.body.match(/\/assets\/[^"']+\.(?:js|css)/g) || [])];

  const list = json(http.get(`${BASE_URL}/api/challenges`, { headers: headers() }));
  const items = Array.isArray(list) ? list : (list && list.content) || [];
  const slugs = items.map((c) => c.slug).filter(Boolean);

  const board = json(http.get(`${BASE_URL}/api/leaderboard/global`, { headers: headers() }));
  const userIds = (Array.isArray(board) ? board : []).map((u) => u.userId).filter(Boolean);

  if (slugs.length === 0) throw new Error('no challenge slugs from /api/challenges');
  return { assets, slugs, userIds };
}

export default function (data) {
  // First visit downloads the bundle; later iterations of the same VU have it cached.
  if (exec.vu.iterationInScenario === 0) {
    group('assets', () => {
      for (const a of data.assets) get(a, 'asset', 'static');
    });
  }
  const locale = pick(LOCALES);

  group('landing', () => {
    get(`/${locale}`, 'page', 'static');
    get('/api/challenges/featured', 'challenges featured');
    get('/api/content/roadmap?locale=' + locale, 'roadmap');
  });
  think(2, 5);

  group('catalogue', () => {
    get('/api/challenges', 'challenges list');
    get('/api/challenges/categories', 'challenge categories');
    get('/api/categories', 'categories');
  });
  think(2, 6);

  group('challenge', () => {
    const slug = pick(data.slugs);
    get(`/api/challenges/slug/${encodeURIComponent(slug)}`, 'challenge by slug');
    get(`/api/challenges/slug/${encodeURIComponent(slug)}/preview`, 'challenge preview');
  });
  think(3, 8);

  group('leaderboard', () => {
    get('/api/leaderboard/global', 'leaderboard global');
    if (data.userIds.length > 0 && Math.random() < 0.5) {
      const id = pick(data.userIds);
      get(`/api/auth/users/${id}/profile`, 'public profile');
      // /badges is left out on purpose: that GET can insert rows (badge unlock), and this
      // test must not write.
    }
  });
  think(2, 5);

  group('news', () => {
    const type = pick(['NEWS', 'CHANGELOG']);
    get(`/api/content/posts?type=${type}&locale=${locale}&page=0&size=20`, 'content posts');
  });
  think(2, 5);
}
