#!/usr/bin/env python3
"""End-to-end smoke test of the running stack, through the Nginx edge like a browser would.

    sh deploy/scripts/generate-dev-secrets.sh
    docker compose -f deploy/docker-compose.yml --profile app up -d --build --wait
    python3 deploy/scripts/smoke-test.py

Uses only the Python standard library. CI runs it after starting the stack.
Each milestone adds its own checks at the end.
"""
import base64, hashlib, hmac, json, re, struct, time, urllib.error, urllib.request, uuid

BASE = "http://localhost:8080"
MAILPIT = "http://localhost:8025"


def call(method, path, body=None, token=None, cookie=None, base=BASE, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(base + path, data=data, method=method)
    for key, value in (headers or {}).items():
        req.add_header(key, value)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    if cookie:
        req.add_header("Cookie", cookie)
    try:
        with urllib.request.urlopen(req) as res:
            return res.status, res.headers, res.read().decode()
    except urllib.error.HTTPError as e:
        return e.code, e.headers, e.read().decode()


def totp(secret_b32, t=None):
    key = base64.b32decode(secret_b32 + "=" * (-len(secret_b32) % 8))
    counter = int((t or time.time()) // 30)
    digest = hmac.new(key, struct.pack(">Q", counter), hashlib.sha1).digest()
    offset = digest[-1] & 0x0F
    code = (struct.unpack(">I", digest[offset:offset + 4])[0] & 0x7FFFFFFF) % 1_000_000
    return f"{code:06d}"


def check(name, condition, detail=""):
    print(("PASS " if condition else "FAIL ") + name + (f"  [{detail}]" if detail and not condition else ""))
    if not condition:
        raise SystemExit(1)


status, headers, body = call("GET", "/login")
check("index.html served for Angular routes", status == 200 and "<app-root" in body)
check("CSP header on pages", "script-src 'self'" in (headers.get("Content-Security-Policy") or ""))

name = "smoke_" + uuid.uuid4().hex[:8]
email = name + "@example.com"
password = "Str0ng!Passw0rd"
status, _, body = call("POST", "/api/auth/register", {"username": name, "email": email, "password": password, "role": "ADMIN"})
check("register 201", status == 201, body)
check("role forced to CUSTOMER", json.loads(body)["role"] == "CUSTOMER")

status, _, body = call("POST", "/api/auth/login", {"login": name, "password": password})
challenge = json.loads(body)
check("login returns MFA_SETUP_REQUIRED", status == 200 and challenge["status"] == "MFA_SETUP_REQUIRED", body)

status, headers, body = call("POST", "/api/auth/login/verify",
                             {"challengeId": challenge["challengeId"], "method": "TOTP", "code": totp(challenge["totpSecret"])})
check("verify TOTP 200", status == 200, body)
session = json.loads(body)
set_cookie = headers.get("Set-Cookie") or ""
check("refresh cookie HttpOnly + SameSite=Strict + Path=/api/auth",
      "HttpOnly" in set_cookie and "SameSite=Strict" in set_cookie and "Path=/api/auth" in set_cookie, set_cookie)
cookie = set_cookie.split(";")[0]

status, _, body = call("GET", "/api/users/me", token=session["accessToken"])
me = json.loads(body)
check("/api/users/me 200 without secrets", status == 200 and "totpSecret" not in body and "password" not in body, body)
check("2FA enabled", me["twoFactorEnabled"] is True)

status, headers, body = call("POST", "/api/auth/refresh", cookie=cookie)
check("refresh 200 with rotated cookie", status == 200 and (headers.get("Set-Cookie") or "").split(";")[0] != cookie, body)
status, _, _ = call("POST", "/api/auth/refresh", cookie=cookie)
check("reusing the old refresh token is rejected", status == 401)

status, _, body = call("POST", "/api/auth/login", {"login": email, "password": password})
challenge = json.loads(body)
check("second login MFA_REQUIRED without secret", challenge["status"] == "MFA_REQUIRED" and not challenge.get("totpSecret"))
status, _, _ = call("POST", "/api/auth/login/email-code", {"challengeId": challenge["challengeId"]})
check("email code 202", status == 202)
time.sleep(1.5)
_, _, body = call("GET", "/api/v1/search?query=" + urllib.request.quote("to:" + email), base=MAILPIT)
messages = json.loads(body)["messages"]
check("email arrived in Mailpit", len(messages) >= 1, body[:300])
_, _, msg = call("GET", "/api/v1/message/" + messages[0]["ID"], base=MAILPIT)
code = re.search(r"\b(\d{6})\b", json.loads(msg)["Text"]).group(1)
status, _, body = call("POST", "/api/auth/login/verify", {"challengeId": challenge["challengeId"], "method": "EMAIL", "code": code})
check("verify emailed code 200", status == 200, body)

status, headers, body = call("GET", "/.well-known/jwks.json")
check("JWKS public through the edge", status == 200 and '"kty":"RSA"' in body.replace(" ", ""))
status, _, body = call("GET", "/api/accounts/me")
check("banking API needs a token", status == 401)

# ---------------- M2: wallets, top-up, P2P transfer ----------------
alice_token = session["accessToken"]


def new_signed_in_user():
    """Registers a user and completes the first TOTP login; returns (username, access token)."""
    username = "smoke_" + uuid.uuid4().hex[:8]
    call("POST", "/api/auth/register", {"username": username, "email": username + "@example.com", "password": password})
    _, _, body = call("POST", "/api/auth/login", {"login": username, "password": password})
    ch = json.loads(body)
    _, _, body = call("POST", "/api/auth/login/verify",
                      {"challengeId": ch["challengeId"], "method": "TOTP", "code": totp(ch["totpSecret"])})
    return username, json.loads(body)["accessToken"]


def wait_for_wallet(token):
    """The wallet is opened asynchronously, from the UserRegistered event on Kafka."""
    for _ in range(40):
        status, _, body = call("GET", "/api/accounts/me", token=token)
        if status == 200:
            return json.loads(body)
        time.sleep(0.5)
    check("wallet opened from UserRegistered", False, body)


bob_name, bob_token = new_signed_in_user()
alice_wallet = wait_for_wallet(alice_token)
check("wallet opened from UserRegistered (Kafka)", alice_wallet["balance"] == 0 and alice_wallet["currency"] == "VND")
wait_for_wallet(bob_token)

status, _, body = call("POST", "/api/sandbox/top-up", {"amount": 100_000}, token=alice_token,
                       headers={"Idempotency-Key": str(uuid.uuid4())})
check("sandbox top-up 201", status == 201 and json.loads(body)["balance"] == 100_000, body)

key = str(uuid.uuid4())
transfer = {"toUsername": bob_name, "amount": 30_000, "currency": "VND", "note": "smoke test"}
status, _, body = call("POST", "/api/transfers", transfer, token=alice_token, headers={"Idempotency-Key": key})
check("transfer 201", status == 201 and json.loads(body)["balanceAfter"] == 70_000, body)
first_id = json.loads(body)["id"]
status, headers, body = call("POST", "/api/transfers", transfer, token=alice_token, headers={"Idempotency-Key": key})
check("retry with the same key replays, no second transfer",
      status == 201 and json.loads(body)["id"] == first_id and headers.get("Idempotent-Replayed") == "true", body)
status, _, body = call("POST", "/api/transfers", transfer, token=alice_token)
check("transfer without Idempotency-Key 400", status == 400 and "idempotency_key_required" in body, body)

_, _, body = call("GET", "/api/accounts/me", token=bob_token)
check("recipient balance 30,000", json.loads(body)["balance"] == 30_000, body)
_, _, body = call("GET", "/api/transactions?limit=5", token=alice_token)
lines = json.loads(body)["items"]
check("history newest first: transfer then top-up",
      [line["amount"] for line in lines] == [-30_000, 100_000], body)
status, _, body = call("GET", "/api/transfers/" + first_id, token=bob_token)
check("recipient sees the transfer as RECEIVED", status == 200 and json.loads(body)["direction"] == "RECEIVED", body)

print("All smoke checks passed for user", me["id"])
