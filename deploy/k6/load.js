// The load of PLAN.md section 2. Profiles (PROFILE=...):
//   target   2,000 customers with thinking time, plus 5 logins a second. Must pass.
//   transfers  only transfers, from 100 a second up until something gives. Finds the limit.
//   hot      the same, but everybody pays ONE wallet (a popular shop). Shows what a lock costs.
import http from 'k6/http';
import { check, sleep } from 'k6';
import { SharedArray } from 'k6/data';

const BASE = __ENV.BASE || 'http://web';
const PROFILE = __ENV.PROFILE || 'target';
const users = new SharedArray('users', () => JSON.parse(open('/work/users.json')));

// Arrival rate, not a number of users: a slow system must not slow down the test ("coordinated omission").
const climb = {
  executor: 'ramping-arrival-rate',
  startRate: 100,
  preAllocatedVUs: 300,
  maxVUs: 1500,
  stages: (__ENV.STEPS || '100,200,400,600,800,1000').split(',').flatMap((rate) => [
    { target: Number(rate), duration: '5s' },
    { target: Number(rate), duration: '25s' },
  ]),
};

export const options = {
  discardResponseBodies: true,
  scenarios: {
    target: {
      customers: {
        executor: 'ramping-vus',
        startVUs: 0,
        stages: [{ duration: '1m', target: 2000 }, { duration: '3m', target: 2000 }, { duration: '10s', target: 0 }],
        exec: 'customer',
      },
      logins: { executor: 'constant-arrival-rate', rate: 5, timeUnit: '1s', duration: '4m', preAllocatedVUs: 20, exec: 'login' },
    },
    transfers: { transfers: { ...climb, exec: 'randomTransfer' } },
    hot: { hot: { ...climb, exec: 'hotTransfer' } },
  }[PROFILE],
  thresholds: PROFILE === 'target' ? {
    'http_req_duration{name:transfer}': ['p(95)<300', 'p(99)<1000'],
    'http_req_duration{name:balance}': ['p(95)<200'],
    'http_req_duration{name:history}': ['p(95)<200'],
    'http_req_duration{name:login}': ['p(95)<1000'],
    http_req_failed: ['rate<0.001'],
    dropped_iterations: ['count<10'],
  } : {
    'http_req_duration{name:transfer}': ['p(95)<300'],
    http_req_failed: ['rate<0.001'],
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

const anyone = () => users[Math.floor(Math.random() * users.length)];
const headers = (user) => ({
  Authorization: `Bearer ${user.token}`,
  'Content-Type': 'application/json',
  'X-Forwarded-For': user.address,
});

function get(user, path, name) {
  const response = http.get(BASE + path, { headers: headers(user), tags: { name } });
  check(response, { [`${name} 200`]: (r) => r.status === 200 });
}

function transfer(from, to) {
  if (from.username === to.username) return;
  const response = http.post(`${BASE}/api/transfers`,
    JSON.stringify({ toUsername: to.username, amount: 1000 + Math.floor(Math.random() * 1000), currency: 'VND', note: 'load' }),
    {
      headers: { ...headers(from), 'Idempotency-Key': `${__VU}-${__ITER}-${Date.now()}` },
      tags: { name: 'transfer' },
    });
  check(response, { 'transfer 201': (r) => r.status === 201 });
}

/** Opens the app, looks at the balance and the history; every fifth time sends money. */
export function customer() {
  const me = users[(__VU - 1) % users.length];
  get(me, '/api/accounts/me', 'balance');
  get(me, '/api/transactions?limit=20', 'history');
  if (Math.random() < 0.2) transfer(me, anyone());
  sleep(3 + Math.random() * 2);
}

/** Only the password step: it is the expensive one, because hashing must be slow. */
export function login() {
  const user = anyone();
  const response = http.post(`${BASE}/api/auth/login`, JSON.stringify({ login: user.username, password: 'Str0ng!Passw0rd' }),
    { headers: headers(user), tags: { name: 'login' } });
  check(response, { 'login 200': (r) => r.status === 200 });
}

export function randomTransfer() {
  transfer(anyone(), anyone());
}

export function hotTransfer() {
  transfer(anyone(), users[0]);
}
