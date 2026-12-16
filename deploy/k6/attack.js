// Attacks on the running app while normal customers keep using it (docs/learn/small-server.md).
// Only for your own test stack. The question is not "are attackers refused?" but "do customers notice?".
//
//   0:00 calm    customers only, to compare with
//   0:30 flood   one address sends as much as it can
//   1:00 guess   many addresses try passwords on one account
//   1:30 spray   many addresses try one password on many accounts: every try costs a slow hash
//   2:00 swarm   hundreds of addresses, each slow enough to pass the limit per address
//   2:30 replay  one transfer sent again and again with the same Idempotency-Key
//   3:00 after   customers only: did the app recover?
import http from 'k6/http';
import { check, fail } from 'k6';
import exec from 'k6/execution';
import { Counter, Rate, Trend } from 'k6/metrics';
import { SharedArray } from 'k6/data';

const BASE = __ENV.BASE || 'http://web';
const FLOOD = Number(__ENV.FLOOD || 500);
const SWARM = Number(__ENV.SWARM || 500);
const users = new SharedArray('users', () => JSON.parse(open('/work/users.json')));
const PHASES = ['calm', 'flood', 'guess', 'spray', 'swarm', 'replay', 'after'];
const SECONDS = 30;

// The first half are customers, the rest belong to the attacker. The last one sends the replay.
const customers = Math.floor(users.length / 2);
const attackers = users.length - 1 - customers;
const attacker = (n) => users[customers + (n % attackers)];
const ok = {};
const time = {};
PHASES.forEach((p) => { ok[p] = new Rate(`customers_ok_${p}`); time[p] = new Trend(`customers_ms_${p}`, true); });
const answers = {};
['flood', 'guess', 'spray', 'swarm', 'replay'].forEach((p) => {
  answers[p] = { ok: new Counter(`${p}_accepted`), refused: new Counter(`${p}_refused`), broken: new Counter(`${p}_broken`) };
});
const replayIds = new Counter('replay_new_transfers');

const attack = (phase, rate) => ({
  executor: 'constant-arrival-rate', exec: phase, rate, timeUnit: '1s', duration: `${SECONDS}s`,
  startTime: `${PHASES.indexOf(phase) * SECONDS}s`, preAllocatedVUs: Math.min(rate, 200), maxVUs: 600, gracefulStop: '5s',
});

export const options = {
  scenarios: {
    customer: {
      executor: 'constant-arrival-rate', rate: Number(__ENV.CUSTOMERS || 10), timeUnit: '1s',
      duration: `${PHASES.length * SECONDS}s`, preAllocatedVUs: 30, maxVUs: 200,
    },
    flood: attack('flood', FLOOD),
    guess: attack('guess', 50),
    spray: attack('spray', 50),
    swarm: attack('swarm', SWARM),
    replay: attack('replay', 20),
  },
  thresholds: {
    ...Object.fromEntries(PHASES.map((p) => [`customers_ok_${p}`, ['rate>0.99']])),
    ...Object.fromEntries(PHASES.map((p) => [`customers_ms_${p}`, ['p(95)<1000']])),
    replay_new_transfers: ['count==1'],
  },
  summaryTrendStats: ['med', 'p(95)', 'max'],
};
Object.keys(options.scenarios).forEach((s) => { options.scenarios[s].exec = s; });

const bearer = (user, extra) => ({
  Authorization: `Bearer ${user.token}`, 'Content-Type': 'application/json', 'X-Forwarded-For': user.address, ...extra,
});
const address = (net, n) => `${net}.${Math.floor(n / 250) % 250}.${(n % 250) + 1}`;

function count(phase, response) {
  const kind = response.status === 429 || response.status === 503 || response.status === 401 ? 'refused'
    : response.status >= 200 && response.status < 300 ? 'ok' : 'broken';
  answers[phase][kind].add(1);
}

const PAGES = ['/api/accounts/me', '/api/transactions?limit=20', '/api/users/me', '/api/notifications'];

/** Looks at a page, or sends money every fifth time. */
export function customer() {
  const n = exec.scenario.iterationInTest;
  const phase = PHASES[Math.min(Math.floor(exec.instance.currentTestRunDuration / 1000 / SECONDS), PHASES.length - 1)];
  const me = users[n % customers];
  const response = n % 5 === 0
    ? http.post(`${BASE}/api/transfers`,
      JSON.stringify({ toUsername: users[(n + 1) % customers].username, amount: 1000, currency: 'VND', note: 'attack test' }),
      { headers: bearer(me, { 'Idempotency-Key': `customer-${n}-${Date.now()}` }), timeout: '10s' })
    : http.get(BASE + PAGES[n % PAGES.length], { headers: bearer(me), timeout: '10s' });
  ok[phase].add(response.status === 200 || response.status === 201);
  time[phase].add(response.timings.duration);
}

export function flood() {
  count('flood', http.get(`${BASE}/api/accounts/me`, { headers: bearer(attacker(0), { 'X-Forwarded-For': '198.51.100.7' }), timeout: '10s' }));
}

export function guess() {
  const n = exec.scenario.iterationInTest;
  count('guess', http.post(`${BASE}/api/auth/login`, JSON.stringify({ login: users[1].username, password: `Guess-${n}-Aa1!` }),
    { headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': address('203.0', n) }, timeout: '10s' }));
}

/** Unknown accounts cost the same hash as real ones, so that the answer time does not tell them apart. */
export function spray() {
  const n = exec.scenario.iterationInTest;
  count('spray', http.post(`${BASE}/api/auth/login`, JSON.stringify({ login: `spray_${n}`, password: 'Summer-2026!' }),
    { headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': address('203.1', n) }, timeout: '10s' }));
}

/** With a valid token, so that every request that passes costs a database query. */
export function swarm() {
  const n = exec.scenario.iterationInTest;
  count('swarm', http.get(`${BASE}/api/transactions?limit=20`,
    { headers: bearer(attacker(n), { 'X-Forwarded-For': address('100.64', n % 500) }), timeout: '10s' }));
}

export function replay() {
  const victim = users[users.length - 1];
  const response = http.post(`${BASE}/api/transfers`,
    JSON.stringify({ toUsername: users[0].username, amount: 5000, currency: 'VND', note: 'replay' }),
    { headers: bearer(victim, { 'Idempotency-Key': `replay-${victim.username}` }), timeout: '10s' });
  count('replay', response);
  if (response.status === 201 && !response.headers['Idempotent-Replayed']) replayIds.add(1);
}

export function setup() {
  const response = http.get(`${BASE}/api/accounts/me`, { headers: bearer(users[0]) });
  if (!check(response, { 'tokens are valid': (r) => r.status === 200 })) fail('Run provision.js first (tokens live 15 minutes)');
}

export function handleSummary(data) {
  const m = (name) => (data.metrics[name] ? data.metrics[name].values : {});
  const rows = PHASES.map((p) => {
    const t = m(`customers_ms_${p}`);
    const a = answers[p] ? `accepted ${m(`${p}_accepted`).count || 0}, refused ${m(`${p}_refused`).count || 0}, broken ${m(`${p}_broken`).count || 0}` : '-';
    return `${p.padEnd(7)} customers ok ${((m(`customers_ok_${p}`).rate || 0) * 100).toFixed(1).padStart(5)}%`
      + `  median ${Math.round(t.med || 0)} ms  95% ${Math.round(t['p(95)'] || 0)} ms  max ${Math.round(t.max || 0)} ms  | attack: ${a}`;
  });
  return { stdout: `\n${rows.join('\n')}\nreplay: ${m('replay_new_transfers').count || 0} transfer(s) booked\n` };
}
