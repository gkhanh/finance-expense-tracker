#!/usr/bin/env python3
"""End-to-end smoke test of the running stack, through the Nginx edge like a browser would.

    sh deploy/scripts/generate-dev-secrets.sh
    docker compose -f deploy/docker-compose.yml --profile app up -d --build --wait
    python3 deploy/scripts/smoke-test.py

Uses only the Python standard library. CI runs it after starting the stack.
Each milestone adds its own checks at the end.
"""
import base64, concurrent.futures, datetime, hashlib, hmac, json, os, re, struct, subprocess, time, urllib.error, urllib.request, uuid

# Not "localhost": Windows tries IPv6 first, where Docker does not listen, and loses 2 s per call.
BASE = "http://127.0.0.1:8080"
MAILPIT = "http://127.0.0.1:8025"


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


DEPLOY = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def in_container(service, command, stdin=""):
    return subprocess.run(["docker", "compose", "-f", DEPLOY + "/docker-compose.yml", "exec", "-T", service, "sh", "-c",
                           command], input=stdin, capture_output=True, text=True, check=True).stdout


# One run registers six users and the limit is ten an hour per address, so a second run needs clean counters.
in_container("redis", "R='redis-cli --no-auth-warning -a '$REDIS_PASSWORD; $R --scan --pattern 'rl:*' | xargs -r $R del")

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
totp_secret = challenge["totpSecret"]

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

# ---------------- M7: expenses, revenues, reports ----------------
alice_token = session["accessToken"]
today = datetime.date.today().isoformat()
salary = {"amount": 20_000_000, "source": "Salary", "date": today}
lunch = {"amount": 45_000, "category": "Food", "description": "Lunch", "date": today}
status, _, body = call("POST", "/api/revenues", salary, token=alice_token, headers={"Idempotency-Key": str(uuid.uuid4())})
check("a salary is written down", status == 201, body)
lunch_key = {"Idempotency-Key": str(uuid.uuid4())}
status, _, body = call("POST", "/api/expenses", lunch, token=alice_token, headers=lunch_key)
check("an expense is written down", status == 201, body)
lunch_id = json.loads(body)["id"]
call("POST", "/api/expenses", lunch, token=alice_token, headers=lunch_key)
_, _, body = call("GET", "/api/expenses", token=alice_token)
check("a double click adds it once", len(json.loads(body)["items"]) == 1, body)
status, _, body = call("PUT", "/api/expenses/" + lunch_id, {**lunch, "amount": 50_000}, token=alice_token)
check("an expense can be corrected", status == 200, body)
_, _, body = call("GET", "/api/reports/summary", token=alice_token)
check("the net balance adds up", json.loads(body)["netBalance"] == 19_950_000, body)
_, _, body = call("GET", "/api/reports/breakdown", token=alice_token)
check("the breakdown knows the category", json.loads(body) == [{"category": "Food", "amount": 50_000}], body)
status, _, _ = call("DELETE", "/api/expenses/" + lunch_id, token=alice_token)
check("an expense can be deleted", status == 204)

# ---------------- M2: wallets, top-up, P2P transfer ----------------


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

# ---------------- M3: deposits and withdrawals through the bank simulator ----------------


def wait_until(fetch, done, timeout=30):
    """Polls fetch() until done(result); deposits and payouts finish asynchronously."""
    deadline = time.time() + timeout
    result = fetch()
    while not done(result) and time.time() < deadline:
        time.sleep(0.5)
        result = fetch()
    return result


def balance(token):
    return json.loads(call("GET", "/api/accounts/me", token=token)[2])["balance"]


status, _, body = call("GET", "/api/deposits/account", token=bob_token)
account = json.loads(body)
check("deposit account number from the bank", status == 200 and account["accountNumber"].isdigit(), body)
status, _, body = call("POST", "/api/sandbox/bank-transfer", {"amount": 500_000}, token=bob_token)
check("sandbox bank transfer accepted 202", status == 202, body)
check("deposit credited through the signed webhook",
      wait_until(lambda: balance(bob_token), lambda b: b == 530_000) == 530_000)

payout = {"amount": 200_000, "beneficiaryAccount": "123456789", "beneficiaryName": "SMOKE TEST"}
status, _, body = call("POST", "/api/withdrawals", payout, token=bob_token, headers={"Idempotency-Key": str(uuid.uuid4())})
check("withdrawal 202, money reserved", status == 202 and json.loads(body)["balance"] == 330_000, body)
withdrawal_id = json.loads(body)["id"]
final = wait_until(lambda: json.loads(call("GET", "/api/withdrawals/" + withdrawal_id, token=bob_token)[2]),
                   lambda w: w["status"] in ("COMPLETED", "FAILED"))
check("withdrawal COMPLETED by the bank's webhook", final["status"] == "COMPLETED", final)

failing = {"amount": 100_000, "beneficiaryAccount": "000123456", "beneficiaryName": "CLOSED ACCOUNT"}
status, _, body = call("POST", "/api/withdrawals", failing, token=bob_token, headers={"Idempotency-Key": str(uuid.uuid4())})
check("second withdrawal 202", status == 202, body)
failed_id = json.loads(body)["id"]
final = wait_until(lambda: json.loads(call("GET", "/api/withdrawals/" + failed_id, token=bob_token)[2]),
                   lambda w: w["status"] in ("COMPLETED", "FAILED"))
check("payout to a closed account FAILED", final["status"] == "FAILED", final)
check("failed withdrawal returned the money", balance(bob_token) == 330_000)

status, _, body = call("POST", "/webhooks/bank", {"eventId": str(uuid.uuid4()), "type": "deposit.received", "data": {}})
check("bank webhook endpoint not reachable through the edge", "invalid_signature" not in body and status != 200, body[:200])

status, _, body = call("POST", "/api/users/me/step-up", {"code": totp(totp_secret, time.time() + 30)}, token=alice_token)
check("step-up with a fresh TOTP code returns a new token", status == 200 and json.loads(body)["accessToken"], body)

# ---------------- M4: notifications ----------------


def feed(token):
    status, _, body = call("GET", "/api/notifications?limit=20", token=token)
    return json.loads(body) if status == 200 else {"items": [], "unreadCount": 0}


bob_feed = wait_until(lambda: feed(bob_token),
                      lambda f: {"TRANSFER_RECEIVED", "DEPOSIT_RECEIVED", "WITHDRAWAL_COMPLETED", "WITHDRAWAL_FAILED"}
                      <= {n["kind"] for n in f["items"]})
check("feed has transfer, deposit and both withdrawal results",
      {"TRANSFER_RECEIVED", "DEPOSIT_RECEIVED", "WITHDRAWAL_COMPLETED", "WITHDRAWAL_FAILED"}
      <= {n["kind"] for n in bob_feed["items"]}, bob_feed)
check("unread count", bob_feed["unreadCount"] >= 4, bob_feed)
status, _, _ = call("PUT", "/api/notifications/read-all", token=bob_token)
check("mark all as read 204", status == 204 and feed(bob_token)["unreadCount"] == 0)
status, _, _ = call("PUT", "/api/notifications/" + bob_feed["items"][0]["id"] + "/read", token=alice_token)
check("someone else's notification is 404", status == 404)


def mails_to(address):
    _, _, body = call("GET", "/api/v1/search?query=" + urllib.request.quote("to:" + address), base=MAILPIT)
    return json.loads(body)["messages"]


bob_mails = wait_until(lambda: mails_to(bob_name + "@example.com"),
                       lambda m: any("Withdrawal failed" in x["Subject"] for x in m))
check("notification emails reached Mailpit", any("Withdrawal failed" in x["Subject"] for x in bob_mails),
      [x["Subject"] for x in bob_mails])

# ---------------- M4: reconciliation and the back office ----------------


def set_chaos(**changes):
    """Switches the bank simulator's faults, from inside its container (it is not public)."""
    settings = {"payoutFailureRate": 0.0, "settleDelayMs": 2000, "responseDelayMs": 0,
                "duplicateWebhooks": False, "shuffleWebhooks": False, "loseWebhooks": False, **changes}
    body = json.dumps(settings)
    answer = in_container("bank-simulator", "bash -c 'exec 3<>/dev/tcp/127.0.0.1/8083; "
                          "{ printf \"PUT /v1/chaos HTTP/1.0\\r\\nAuthorization: Bearer %s\\r\\n"
                          "Content-Type: application/json\\r\\nContent-Length: " + str(len(body)) +
                          "\\r\\n\\r\\n\" \"$BANK_API_KEY\"; cat; } >&3; cat <&3'", body)
    check("bank simulator chaos set", " 200 " in answer.splitlines()[0], answer[:300])


status, _, _ = call("GET", "/api/admin/recon/issues", token=bob_token)
check("a customer cannot open the back office", status == 403)

admin_name = "smoke_" + uuid.uuid4().hex[:8]
call("POST", "/api/auth/register", {"username": admin_name, "email": admin_name + "@example.com", "password": password})
subprocess.run(["sh", "deploy/scripts/set-role.sh", admin_name, "ADMIN"], cwd=os.path.dirname(DEPLOY), check=True,
               capture_output=True)
_, _, body = call("POST", "/api/auth/login", {"login": admin_name, "password": password})
ch = json.loads(body)
_, _, body = call("POST", "/api/auth/login/verify",
                  {"challengeId": ch["challengeId"], "method": "TOTP", "code": totp(ch["totpSecret"])})
admin_token = json.loads(body)["accessToken"]
check("role given by set-role.sh is in the token", json.loads(body)["user"]["role"] == "ADMIN", body)

today = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=7))).date().isoformat()


def reconcile():
    status, _, body = call("PUT", "/api/admin/recon/runs/" + today, {}, token=admin_token)
    check("reconciliation of today runs", status == 200, body)
    _, _, body = call("GET", "/api/admin/recon/issues?status=OPEN", token=admin_token)
    return [i for i in json.loads(body)
            if account["accountNumber"] in i["details"] or withdrawal_id in i["details"]]


check("deposits and payouts of this run match the bank's statement", reconcile() == [])
set_chaos(loseWebhooks=True)
try:
    call("POST", "/api/sandbox/bank-transfer", {"amount": 123_000}, token=bob_token)
finally:
    set_chaos()
issues = reconcile()
check("a lost webhook is found by reconciliation",
      [(i["kind"], i["bankAmount"]) for i in issues] == [("MISSING_IN_LEDGER", 123_000)], issues)
status, _, body = call("PUT", "/api/admin/recon/issues/" + issues[0]["id"] + "/resolution", {"note": "Smoke test"},
                       token=admin_token)
check("issue resolved with a note", status == 200 and json.loads(body)["resolvedBy"] == admin_name, body)

_, _, body = call("GET", "/api/admin/customers?username=" + bob_name, token=admin_token)
bob_id = json.loads(body)["id"]
status, _, body = call("PUT", "/api/admin/customers/" + bob_id + "/status", {"status": "FROZEN", "reason": "Smoke test"},
                       token=admin_token)
check("admin freezes a customer", status == 200 and json.loads(body)["status"] == "FROZEN", body)
status, _, body = call("POST", "/api/transfers", {"toUsername": name, "amount": 1_000, "currency": "VND"},
                       token=bob_token, headers={"Idempotency-Key": str(uuid.uuid4())})
check("a frozen customer cannot send", status == 422 and "account_frozen" in body, body)
call("PUT", "/api/admin/customers/" + bob_id + "/status", {"status": "ACTIVE", "reason": "Smoke test"}, token=admin_token)
_, _, body = call("GET", "/api/admin/actions", token=admin_token)
mine = [a["action"] for a in json.loads(body) if a["adminUsername"] == admin_name]
check("every staff action is recorded",
      sorted(mine) == ["CUSTOMER_FROZEN", "CUSTOMER_UNFROZEN", "ISSUE_RESOLVED", "RECON_RUN", "RECON_RUN"], mine)
status, _, body = call("GET", "/api/admin/audit-log?username=" + admin_name, token=admin_token)
check("security events come from identity-service", status == 200 and "ROLE_CHANGED" in body, body[:300])

# ---------------- M4: closing an account ----------------
carol_name, carol_token = new_signed_in_user()
wait_for_wallet(carol_token)
call("POST", "/api/sandbox/top-up", {"amount": 5_000}, token=carol_token, headers={"Idempotency-Key": str(uuid.uuid4())})


def close_account():
    return call("POST", "/api/accounts/me/closure", {}, token=carol_token, headers={"Idempotency-Key": str(uuid.uuid4())})


status, _, body = close_account()
check("an account with money cannot be closed", status == 422 and "balance_not_zero" in body, body)
call("POST", "/api/transfers", {"toUsername": bob_name, "amount": 5_000, "currency": "VND"}, token=carol_token,
     headers={"Idempotency-Key": str(uuid.uuid4())})
status, _, body = close_account()
check("the empty account is closed", status == 200 and json.loads(body)["status"] == "CLOSED", body)


def register_as(username, address):
    return call("POST", "/api/auth/register", {"username": username, "email": address, "password": password})[0]


status = wait_until(lambda: call("POST", "/api/auth/login", {"login": carol_name, "password": password})[0],
                    lambda s: s == 401, timeout=20)
check("identity-service erased the user: the old login is refused", status == 401, status)
status = register_as(carol_name, "other_" + carol_name + "@example.com")
check("the username is never given out again", status == 409, status)
status = register_as("smoke_" + uuid.uuid4().hex[:8], carol_name + "@example.com")
check("the email can register again", status == 201, status)

# ---------------- M5: hardening ----------------
for attack in ("UPDATE postings SET amount = 0", "ALTER TABLE postings DISABLE TRIGGER USER"):
    answer = in_container("postgres", f"psql -U core_app -d core -c '{attack}' 2>&1 || true")
    check("the application may not: " + attack, "permission denied" in answer or "must be owner" in answer, answer)
# Last: it uses up this address's allowance for a moment.
with concurrent.futures.ThreadPoolExecutor(20) as pool:
    answers = list(pool.map(lambda _: call("GET", "/api/accounts/me"), range(200)))
refused = [json.loads(body)["code"] for status, _, body in answers if status == 429]
check("a flood from one address is stopped at the edge", set(refused) == {"rate_limited"}, refused[:3])

print("All smoke checks passed for user", me["id"])
