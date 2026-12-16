// Creates customers the way real ones appear (register, set up 2FA, wallet, money) and writes their
// tokens to /work/users.json. Tokens live 15 minutes, so run load.js right after it.
import http from 'k6/http';
import crypto from 'k6/crypto';
import { sleep } from 'k6';

const BASE = __ENV.BASE || 'http://web';
const COUNT = Number(__ENV.USERS || 2000);
const BATCH = 8; // Nginx lets 8 password requests in at once
const PASSWORD = 'Str0ng!Passw0rd';
const JSON_HEADERS = { 'Content-Type': 'application/json' };

export const options = { setupTimeout: '10m', batch: BATCH, batchPerHost: BATCH, iterations: 1, vus: 1 };

function base32(text) {
  const bytes = [];
  let bits = 0;
  let value = 0;
  for (const c of text) {
    value = ((value << 5) | 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'.indexOf(c)) & 0xffff;
    bits += 5;
    if (bits >= 8) {
      bits -= 8;
      bytes.push((value >>> bits) & 0xff);
    }
  }
  return new Uint8Array(bytes).buffer;
}

function totp(secret) {
  const counter = new ArrayBuffer(8);
  new DataView(counter).setUint32(4, Math.floor(Date.now() / 30000));
  const mac = new DataView(crypto.hmac('sha1', base32(secret), counter, 'binary'));
  const offset = mac.getUint8(19) & 0xf;
  return String((mac.getUint32(offset) & 0x7fffffff) % 1000000).padStart(6, '0');
}

function all(requests, expected) {
  return http.batch(requests).map((response) => {
    if (response.status !== expected) {
      throw new Error(`${response.request.url}: ${response.status} ${response.body}`);
    }
    return response.json();
  });
}

// An address of its own for every customer. 198.18.0.0/15 is reserved for load tests (RFC 2544).
const address = (i) => ({ 'X-Forwarded-For': `198.18.${i >> 8}.${i & 255}` });

const post = (path, body, headers) => ({
  method: 'POST', url: BASE + path, body: JSON.stringify(body), params: { headers: { ...JSON_HEADERS, ...headers } },
});

export function setup() {
  const run = Date.now().toString(36);
  const users = [];
  for (let start = 0; start < COUNT; start += BATCH) {
    const batch = [];
    for (let i = start; i < Math.min(start + BATCH, COUNT); i++) batch.push({ username: `load_${run}_${i}`, from: address(i) });
    all(batch.map((u) => post('/api/auth/register',
      { username: u.username, email: `${u.username}@example.com`, password: PASSWORD }, u.from)), 201);
    const challenges = all(batch.map((u) => post('/api/auth/login', { login: u.username, password: PASSWORD }, u.from)), 200);
    const sessions = all(challenges.map((c, i) => post('/api/auth/login/verify',
      { challengeId: c.challengeId, method: 'TOTP', code: totp(c.totpSecret) }, batch[i].from)), 200);
    batch.forEach((u, i) => users.push({ username: u.username, token: sessions[i].accessToken, address: u.from['X-Forwarded-For'] }));
  }
  // The wallets open from an event, so the last ones need a moment.
  const auth = (u) => ({ Authorization: `Bearer ${u.token}`, 'X-Forwarded-For': u.address });
  for (let tries = 0; http.get(`${BASE}/api/accounts/me`, { headers: auth(users[COUNT - 1]) }).status !== 200; tries++) {
    if (tries > 120) throw new Error('The wallets were not opened');
    sleep(0.5);
  }
  sleep(3);
  for (let start = 0; start < COUNT; start += BATCH) {
    all(users.slice(start, start + BATCH).map((u, i) => post('/api/sandbox/top-up', { amount: 50000000 },
      { ...auth(u), 'Idempotency-Key': `top-up-${run}-${start + i}` })), 201);
  }
  return users;
}

export default function () {}

export function handleSummary(data) {
  if (!data.setup_data) return { stdout: 'FAILED: the error is above\n' };
  return { '/work/users.json': JSON.stringify(data.setup_data), stdout: `${data.setup_data.length} customers ready\n` };
}
