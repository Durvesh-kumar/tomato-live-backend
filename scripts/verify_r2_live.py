#!/usr/bin/env python3
import base64
import concurrent.futures
import hashlib
import hmac
import json
import os
import ssl
import sys
import time
import urllib.error
import urllib.request
import uuid

BASE_URL = (
    sys.argv[1]
    if len(sys.argv) > 1
    else os.getenv("BASE_URL", "http://localhost:8080")
).rstrip("/")
WEBHOOK_SECRET = os.getenv("WEBHOOK_SECRET", "whsec_aiopen_r2_test")
TIMEOUT = float(os.getenv("TIMEOUT", "15"))

passed = 0
failed = 0


def check(name: str, ok: bool, detail: str = ""):
    global passed, failed
    if ok:
        passed += 1
        print(f"[PASS] {name}" + (f" — {detail}" if detail else ""))
    else:
        failed += 1
        print(f"[FAIL] {name}" + (f" — {detail}" if detail else ""))


def unwrap_data(payload):
    if not isinstance(payload, dict):
        return {}
    if isinstance(payload.get("data"), dict):
        return payload["data"]
    return payload


def parse_json(raw: str):
    try:
        return json.loads(raw)
    except Exception:
        return None


def decode_jwt_claims(token: str) -> dict:
    try:
        parts = token.split(".")
        if len(parts) != 3:
            return {}
        b64 = parts[1] + "=" * (-len(parts[1]) % 4)
        return json.loads(base64.urlsafe_b64decode(b64).decode("utf-8", errors="replace"))
    except Exception:
        return {}


def http_req(method: str, path: str, body=None, headers=None, timeout=TIMEOUT):
    hdrs = {"Accept": "application/json"}
    if headers:
        hdrs.update(headers)
    data = None
    if body is not None:
        if isinstance(body, (dict, list)):
            data = json.dumps(body).encode("utf-8")
            hdrs.setdefault("Content-Type", "application/json")
        else:
            data = body.encode("utf-8") if isinstance(body, str) else body
            hdrs.setdefault("Content-Type", "application/json")

    req = urllib.request.Request(f"{BASE_URL}{path}", data=data, headers=hdrs, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return resp.status, raw, dict(resp.headers)
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        return e.code, raw, dict(e.headers)
    except Exception as e:
        return 0, str(e), {}


def _extract_raw_socket(resp):
    fp = getattr(resp, "fp", None)
    raw = getattr(fp, "raw", None)
    if raw is None:
        return None
    sock = getattr(raw, "_sock", None)
    if sock is not None:
        return sock
    inner = getattr(raw, "sock", None)
    if inner is not None:
        return getattr(inner, "_sock", inner)
    return None


def check_sse_stream(path: str, headers: dict, wait_seconds: float = 10.0):
    url = f"{BASE_URL}{path}"
    req_headers = {
        "Accept": "text/event-stream",
        "Cache-Control": "no-cache",
    }
    req_headers.update(headers or {})

    req = urllib.request.Request(url, headers=req_headers, method="GET")
    ctx = ssl.create_default_context() if url.startswith("https://") else None

    deadline = time.monotonic() + wait_seconds
    lines = []
    try:
        with urllib.request.urlopen(req, timeout=wait_seconds, context=ctx) as resp:
            status = resp.status
            content_type = (resp.headers.get("Content-Type") or "").lower()

            if status != 200:
                body = resp.read(256).decode("utf-8", errors="replace")
                return False, f"status={status} ct={content_type!r} body={body!r}"

            if "text/event-stream" not in content_type:
                return False, f"status={status} invalid content-type={content_type!r}"

            raw_sock = _extract_raw_socket(resp)
            if raw_sock is not None:
                try:
                    raw_sock.settimeout(2.0)
                except Exception:
                    pass

            while time.monotonic() < deadline:
                try:
                    raw_line = resp.readline()
                except TimeoutError:
                    continue
                except Exception:
                    break

                if not raw_line:
                    time.sleep(0.1)
                    continue

                text_line = raw_line.decode("utf-8", errors="replace").strip()
                if text_line:
                    lines.append(text_line)

                joined = " ".join(lines).lower()
                if (
                    "event:" in joined
                    or "data:" in joined
                    or "connected" in joined
                    or "location-update" in joined
                ):
                    break

            sample = " | ".join(lines)[:140]
            low = sample.lower()
            sse_payload_ok = bool(lines) and (
                "event:" in low
                or "data:" in low
                or "connected" in low
                or "location-update" in low
            )
            return sse_payload_ok, f"status={status} ct={content_type!r} sample={sample!r}"
    except urllib.error.HTTPError as e:
        body = e.read(256).decode("utf-8", errors="replace")
        return False, f"status={e.code} body={body!r}"
    except Exception as e:
        return False, str(e)


def sign_webhook(raw_body: str, secret: str, ts: int | None = None) -> str:
    t = int(time.time()) if ts is None else ts
    payload = f"{t}.{raw_body}".encode("utf-8")
    digest = hmac.new(secret.encode("utf-8"), payload, hashlib.sha256).hexdigest()
    return f"t={t},v1={digest}"


class ActorStore:
    def __init__(self, payload: dict):
        self.riders = payload.get("riders") or []
        self.restaurants = payload.get("restaurants") or []
        self.customers = payload.get("customers") or []
        self.admins = payload.get("admins") or []
        self.managers = payload.get("managers") or []

    def pick(self, role: str, index: int = 0) -> dict:
        bucket = getattr(self, role, None) or []
        if index < len(bucket) and isinstance(bucket[index], dict):
            return bucket[index]
        return {"id": "", "token": ""}

    def auth_header(self, role: str, index: int = 0) -> dict:
        token = (self.pick(role, index).get("token") or "").strip()
        return {"Authorization": f"Bearer {token}"} if token else {}

    def dump_tokens(self):
        print("\n--- Extracted Eval Actors (ID + Token Claims) ---")
        for role in ("riders", "restaurants", "customers", "admins", "managers"):
            for i, actor in enumerate(getattr(self, role) or []):
                tok = (actor.get("token") or "").strip()
                c = decode_jwt_claims(tok) if tok else {}
                print(
                    f"[{'OK' if tok else 'MISSING'}] {role}[{i}] id={actor.get('id')} "
                    f"role={c.get('role')} ver={c.get('tokenVersion')}"
                )
        print("------------------------------------------------\n")


def main():
    # 0. Health & Docs
    st, _, _ = http_req("GET", "/actuator/health")
    check("health: /actuator/health 200", st == 200, f"status={st}")

    st_docs, _, _ = http_req("GET", "/docs")
    check("docs: /docs reachable", st_docs in (200, 301, 302, 307, 308), f"status={st_docs}")

    # 1. Eval Actors (M1)
    st, raw, _ = http_req(
        "POST",
        "/api/eval/actors",
        {
            "riders": 2,
            "restaurants": 1,
            "customers": 1,
            "near": {"lat": 28.6279, "lng": 77.3649},
            "rider_capacity": 2,
        },
    )
    store = ActorStore(unwrap_data(parse_json(raw) or {}))
    check("creator/actors: seed 200", st == 200 and len(store.riders) >= 1, f"status={st}")
    store.dump_tokens()

    st_bad, raw_bad, _ = http_req("POST", "/api/eval/actors", {"riders": -1})
    check("creator/actors: invalid rejected (400/422)", st_bad in (400, 422), f"status={st_bad} body={raw_bad[:100]}")

    cust = store.pick("customers", 0)
    rest = store.pick("restaurants", 0)
    r1 = store.pick("riders", 0)
    r2 = store.pick("riders", 1) if len(store.riders) > 1 else r1

    cust_hdr = store.auth_header("customers", 0)
    rest_hdr = store.auth_header("restaurants", 0)
    r1_hdr = store.auth_header("riders", 0)
    r2_hdr = store.auth_header("riders", 1) if len(store.riders) > 1 else r1_hdr

    # 2. Order + Idempotency (M2)
    idem_key = f"idem-{uuid.uuid4()}"
    order_payload = {
        "restaurantId": rest["id"],
        "totalAmount": 250.00,
        "restaurantLat": 28.6279,
        "restaurantLng": 77.3649,
        "deliveryLat": 28.6350,
        "deliveryLng": 77.3720,
        "deliveryAddress": "Sector 62, Noida",
    }
    st, raw, _ = http_req("POST", "/api/orders", order_payload, {**cust_hdr, "Idempotency-Key": idem_key})
    order_data = unwrap_data(parse_json(raw) or {})
    order_id = order_data.get("id")
    check(
        "order: create 201 + id/status/total",
        st == 201 and bool(order_id) and "status" in order_data and "total" in order_data,
        f"status={st}, id={order_id}",
    )

    st_rep, raw_rep, _ = http_req("POST", "/api/orders", order_payload, {**cust_hdr, "Idempotency-Key": idem_key})
    rep_id = unwrap_data(parse_json(raw_rep) or {}).get("id")
    check("order: idempotent replay same id", st_rep in (200, 201) and rep_id == order_id, f"status={st_rep}")

    # 3. Payment Initiate + Webhook (M6)
    if order_id:
        st_p, _, _ = http_req(
            "POST",
            "/api/payments/initiate",
            {
                "order_id": order_id,
                "amount": 250.00,
                "currency": "INR",
                "provider": "MOCK_GATEWAY",
                "idempotency_key": f"pay-{uuid.uuid4()}",
            },
            cust_hdr,
        )
        check("payment: initiate 200", st_p in (200, 201), f"status={st_p}")

        wh_body = json.dumps({
            "id": f"evt_{uuid.uuid4().hex[:12]}",
            "type": "payment.succeeded",
            "data": {"order_id": order_id, "amount": 250.00},
        })
        st_w, _, _ = http_req("POST", "/api/payments/webhook", wh_body, {"X-Signature": sign_webhook(wh_body, WEBHOOK_SECRET)})
        check("payment: signed webhook 200", st_w == 200, f"status={st_w}")

        st_wr, _, _ = http_req("POST", "/api/payments/webhook", wh_body, {"X-Signature": sign_webhook(wh_body, WEBHOOK_SECRET)})
        check("payment: replay webhook safe 200", st_wr == 200, f"status={st_wr}")

        st_wf, _, _ = http_req("POST", "/api/payments/webhook", wh_body, {"X-Signature": "t=1,v1=deadbeef"})
        check("payment: forged webhook 401", st_wf == 401, f"status={st_wf}")

    # 4. Rider Location (M3)
    st_l, _, _ = http_req("POST", f"/api/riders/{r1['id']}/location", {"lat": 28.6285, "lng": 77.3655}, r1_hdr)
    check("location: rider ping 200", st_l == 200, f"status={st_l}")

    st_lb, _, _ = http_req("POST", f"/api/riders/{r1['id']}/location", {"lat": 999.0, "lng": 77.3655}, r1_hdr)
    check("location: invalid coords 400", st_lb == 400, f"status={st_lb}")

    # 5. State Machine (M2)
    if order_id:
        for _ in range(6):
            st_s, raw_s, _ = http_req("GET", f"/api/orders/{order_id}/status", None, cust_hdr)
            if unwrap_data(parse_json(raw_s) or {}).get("status") == "ACCEPTED":
                break
            time.sleep(0.75)
        st_r, _, _ = http_req("POST", f"/api/orders/{order_id}/status", {"status": "READY"}, rest_hdr)
        check("order: transition to READY 200", st_r == 200, f"status={st_r}")

        st_ill, _, _ = http_req("POST", f"/api/orders/{order_id}/status", {"status": "DELIVERED"}, r1_hdr)
        check("order: illegal jump rejected", st_ill in (400, 403, 409), f"status={st_ill}")

    # 6. Dispatch Offers & Concurrent Accept (M4)
    offers = []
    st_o = 0
    for _ in range(6):
        st_o, raw_o, _ = http_req("GET", f"/api/riders/{r1['id']}/offers", None, r1_hdr)
        offers = unwrap_data(parse_json(raw_o) or {}).get("offers") or []
        if st_o == 200 and offers:
            break
        time.sleep(0.75)
    check("rider: offers 200", st_o == 200, f"status={st_o}, count={len(offers)}")

    winner_hdr = None
    winner_id = None
    if offers:
        offer_id = offers[0]["offer_id"]
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            f1 = pool.submit(http_req, "POST", f"/api/riders/{r1['id']}/offers/{offer_id}/accept", None, r1_hdr)
            f2 = pool.submit(http_req, "POST", f"/api/riders/{r2['id']}/offers/{offer_id}/accept", None, r2_hdr)
            c1 = f1.result()[0]
            c2 = f2.result()[0]
        if c1 == 200:
            winner_hdr, winner_id = r1_hdr, r1["id"]
        elif c2 == 200:
            winner_hdr, winner_id = r2_hdr, r2["id"]
        check(
            "dispatch: concurrent accept zero double-win",
            200 in (c1, c2) and any(x in (403, 404, 409) for x in (c1, c2)),
            f"codes={[c1, c2]}",
        )

    # 7. SSE Live Track (M5)
    if order_id:
        ok_sse, detail_sse = check_sse_stream(f"/api/orders/{order_id}/track", cust_hdr, wait_seconds=10.0)
        check("notification/track: SSE stream opens", ok_sse, detail_sse)

        if winner_hdr and winner_id:
            st_pk, _, _ = http_req("POST", f"/api/orders/{order_id}/status", {"status": "PICKED_UP"}, winner_hdr)
            if st_pk == 200:
                http_req("POST", f"/api/riders/{winner_id}/location", {"lat": 28.6301, "lng": 77.3680}, winner_hdr)

    # 8. AI Support (M7)
    if order_id:
        st_s, raw_s, _ = http_req("POST", "/api/support/ask", {"orderId": order_id, "question": "where is my order?"}, cust_hdr)
        s_data = unwrap_data(parse_json(raw_s) or {})
        check("support: grounded ask 200", st_s == 200 and s_data.get("grounded") is True, f"status={st_s}")

    st_sb, _, _ = http_req("POST", "/api/support/ask", {"question": "missing orderId"}, cust_hdr)
    check("support: validation error 400", st_sb == 400, f"status={st_sb}")

    print(f"\nSummary: PASS={passed}, FAIL={failed}")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()



    BASE_URL= scripts/verify_r2_live.py