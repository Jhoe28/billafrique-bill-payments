# BillAfrique: bill payment service

A Spring Boot service that lets a customer pay a bill (airtime, electricity, TV) from their wallet balance. It debits the wallet and calls a third-party biller to fulfil the payment.

The interesting part of this task is the biller. It can succeed, fail, stay pending, error before recording the payment, or time out **after** processing it. The service is built around one rule:

> **Only refund when the biller has definitely not fulfilled the bill. When the outcome is uncertain, keep the money and find out.**

Refunding on a timeout that actually succeeded gives away free airtime. Never retrying an error that wasn't recorded leaves a customer charged for nothing. Both are handled.

---

## The logic

### The core problem

A bill payment changes **two systems we can't update together**: our wallet database, and the biller's system. There is no shared transaction between them, so there will always be moments where one has changed and the other hasn't, or where we simply don't know what the other side did (a timeout). The design can't remove those moments. What it can do is decide **which way they fail**, and make sure every uncertain payment ends up resolved correctly.

Every decision below follows from that.

### Principle 1: Take the money first, then call the biller

The wallet is debited **before** the biller is called. The alternative, calling first and debiting after, risks the customer getting airtime they can't pay for: two payments could both be sent to the biller and then the second debit finds the balance already spent. Debiting first means the worst case is that we're briefly holding the customer's money, which we can always give back. We can't take back airtime.

### Principle 2: Judge each biller response by what it *proves*

The biller's answers fall into three groups, and the action depends only on which group a response is in:

| The response **proves**… | Biller responses | What we do |
|---|---|---|
| The bill **was paid** | `200 SUCCESS` | Mark `SUCCESSFUL`. Done. |
| The bill **was not** paid | `200 FAILED`, `400` invalid request | Mark `FAILED` and **refund**. Done. |
| **Nothing** (yet) | `200 PENDING`, `5xx`, timeout, connection error, unreadable body, unknown status, `409` | **Hold the money and find out.** No refund. |

The key point is the third row. The biller's own docs say a `5xx` means the payment "may or may not have been processed". The mock proves it: one customer gets a `504` even though the payment went through. So an error is **not** a failure. Treating it as one would refund money for airtime that was delivered.

### Principle 3: When unsure, ask, don't guess

Uncertain payments (`PENDING` / `UNKNOWN`) are picked up by a background **reconciler**, which asks the biller `GET /v1/payments/{requestRef}`:

- **It has a final answer** (`SUCCESS` / `FAILED`): apply it (refund if failed).
- **It says `404`** (no record): our original request never landed, so it's safe to send it again.
- **Still pending or erroring:** wait and ask again later, with growing gaps (2s, 4s, 8s … up to 5 min).
- **Still no answer after 20 tries:** stop and flag `MANUAL_REVIEW` for a human. The money is **not** auto-refunded, because "we couldn't find out" still isn't proof it failed.

### Principle 4: Every retry must be safe to repeat

Retries happen at two levels, and each has its own protection against double-charging:

1. **Customer → us:** the customer's app may double-tap or retry after a network blip. The required `Idempotency-Key` header means the second request returns the **original** payment instead of creating a new one. A database unique constraint enforces this even if both requests arrive at the same instant.
2. **Us → biller:** each payment gets one `requestRef` that is **reused on every retry**. If we re-send a payment the biller already has, it answers `409 Duplicate` instead of charging twice. That's what makes "404 → re-send" safe even if the original was just slow.

### Principle 5: Money and status change together, or not at all

Changes that belong together happen in **one database transaction**:

- *Create payment + debit wallet + write ledger entry*: there's never a debit without a payment record, or the reverse.
- *Mark FAILED + refund wallet + write ledger entry*: a failed payment is always refunded, and only ever once. Once a payment is final it can never change again, so a refund can't be applied twice.

The biller HTTP call deliberately happens **between** transactions, never inside one. Holding a database lock while waiting up to 5 seconds on a third party would slow everything down.

### Principle 6: Concurrent payments can't overspend

The debit is a single SQL statement that checks and subtracts at once:

```sql
UPDATE wallets SET balance = balance - :amount WHERE id = :id AND balance >= :amount
```

If it updates 0 rows, the funds were insufficient. Because the check and the subtraction are one atomic step, two simultaneous payments can't both see "enough money". A test fires 10 parallel ₦200 payments at a ₦1,000 wallet: exactly 5 succeed and the balance ends at ₦0.00, never negative.

### "What if it breaks here?"

| Failure | What happens |
|---|---|
| Customer has insufficient funds | Rejected with `422` before anything is debited or sent to the biller. |
| Customer taps "Pay" twice | Same `Idempotency-Key` → the original payment is returned and charged once. |
| Biller says `FAILED` or `400` | Refunded immediately, in the same transaction as the status change. |
| Biller says `PENDING` | `202` to the customer; the reconciler polls until it's final. |
| Biller returns `500` and never recorded it | `UNKNOWN`, no refund → reconciler gets `404` → re-sends with the same `requestRef` → `SUCCESS`. |
| Biller times out but **did** process it | `UNKNOWN`, no refund → reconciler gets `SUCCESS` → done, nothing sent twice. |
| Biller is completely down | Each payment becomes `UNKNOWN` (money held) and is retried with backoff; `MANUAL_REVIEW` after max attempts. |
| **Our service crashes** after debiting but before calling the biller | The payment is left in `PROCESSING` with a "check by" time 60s ahead. The reconciler picks it up, gets `404`, and sends it. (With a persistent database; see trade-offs.) |
| Our service crashes after the biller answered but before we saved it | Same as above: still `PROCESSING` → reconciler asks the biller → applies the real answer. |
| The request thread and the reconciler update the same payment at once | Optimistic locking (`@Version`): one update wins and the other re-reads. Final states are never changed, so no double refund. |

---

## How to run it

**Prerequisites:** Java 21 and Docker (for the mock biller). Maven is not needed because the wrapper (`mvnw`) downloads it.

```bash
# 1. Start the mock biller (from the mock-biller folder)
docker compose up -d

# 2. Start this service (from this folder). It listens on http://localhost:8080
./mvnw spring-boot:run          # macOS / Linux / Git Bash
mvnw.cmd spring-boot:run        # Windows PowerShell / cmd

# 3. Run the tests (no Docker needed: the biller is simulated with WireMock)
./mvnw test
```

The biller URL is configurable in `src/main/resources/application.properties` (`billpay.biller.base-url`, default `http://localhost:8089`).

### Seeded wallets

The database is in-memory H2, so every start is fresh, with three wallets:

| walletId | Owner        | Balance (NGN) |
|---------:|--------------|--------------:|
| 1        | Ada Okafor   | 50,000.00     |
| 2        | Tunde Bakare | 10,000.00     |
| 3        | Chioma Eze   | 500.00 (for trying insufficient funds) |

### Demo script

`scripts/demo.sh` runs every biller scenario against the real mock and shows the wallet balance and ledger before and after (use Git Bash on Windows):

```bash
bash scripts/demo.sh
```

The mock biller decides its behaviour from the **last digit of `customerId`**. I worked this out by probing it (it is WireMock under the hood, and `GET /__admin/mappings` shows its rules). The service does **not** depend on this. It's only useful for reproducing each case:

| Last digit | Mock biller behaviour | What this service does | Final state |
|---|---|---|---|
| 0–5 | 200 `SUCCESS` | Marks payment `SUCCESSFUL` | Debited |
| 6 | 200 `FAILED` | Marks `FAILED` and refunds the wallet in the same DB transaction | Refunded |
| 7 | 200 `PENDING`, `SUCCESS` ~10s later | Returns `202 PENDING`; reconciler polls status until final | Debited |
| 8 | 500, payment **not** recorded | `202 UNKNOWN`, **no refund**; reconciler gets 404 on status, re-submits with the **same** `requestRef`, gets `SUCCESS` | Debited |
| 9 | 504 after 2s, payment **was** processed | `202 UNKNOWN`, **no refund**; reconciler's status check returns `SUCCESS`, so nothing is re-sent | Debited |
| — | 400 (invalid fields) | Definite rejection: `FAILED` + refund | Refunded |

---

## API

### 1. Pay a bill: `POST /api/v1/payments`

The `Idempotency-Key` header is **required**. A retry with the same key returns the original payment instead of charging again.

```bash
curl -i -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: 6f1c2a1e-order-123" \
  -d '{"walletId": 1, "billerCode": "MTN-AIRTIME", "customerId": "08031234561", "amount": 500}'
```

```json
{
  "paymentId": "88f009bf-1357-4ecc-9cef-2122a0acb887",
  "walletId": 1,
  "billerCode": "MTN-AIRTIME",
  "customerId": "08031234561",
  "amount": 500.00,
  "status": "SUCCESSFUL",
  "message": "Payment successful",
  "billerReference": "BA-a349aace7957461893515088fc2e046f",
  "createdAt": "2026-12-15T23:24:21.476348Z",
  "updatedAt": "2026-12-15T23:24:22.019239Z"
}
```

| HTTP | When |
|---|---|
| `201 Created` | The payment reached a final state: `SUCCESSFUL` or `FAILED` (refunded). |
| `202 Accepted` | Not final yet (`PENDING` / `UNKNOWN`). Poll the status endpoint. |
| `400` | Invalid body or missing `Idempotency-Key`. The response lists each invalid field. |
| `404` | Wallet not found. |
| `422` | Insufficient funds (nothing is debited and the biller is not called), or the `Idempotency-Key` was reused with a different request. |

A replayed request returns the same body with the header `Idempotent-Replayed: true`. Errors use the RFC 9457 `application/problem+json` format.

### 2. Check a payment: `GET /api/v1/payments/{paymentId}`

```bash
curl http://localhost:8080/api/v1/payments/88f009bf-1357-4ecc-9cef-2122a0acb887
```

### 3. Wallet balance: `GET /api/v1/wallets/{walletId}`

```bash
curl http://localhost:8080/api/v1/wallets/1
# {"walletId":1,"ownerName":"Ada Okafor","balance":48800.00,"currency":"NGN"}
```

Extra: `GET /api/v1/wallets/{walletId}/transactions` returns the ledger (every `DEBIT` and `REFUND`) behind the balance.

### Payment statuses

| Status | Meaning | Money |
|---|---|---|
| `PROCESSING` | Wallet debited, biller call in flight | Held |
| `PENDING` | Biller accepted it and is still working | Held |
| `UNKNOWN` | Biller errored or timed out, so it may or may not have gone through | Held |
| `SUCCESSFUL` | Final: bill paid | Spent |
| `FAILED` | Final: biller definitely didn't fulfil it | Refunded |
| `MANUAL_REVIEW` | Reconciler couldn't get an answer after max attempts | Held until a human resolves it |

---

## How it works

```
POST /payments
  │
  ├─ 1. Idempotency check: key seen before? → return the original payment
  │
  ├─ 2. DB transaction A: insert payment (PROCESSING) + atomic wallet debit + ledger DEBIT
  │        UPDATE wallets SET balance = balance - :amt WHERE id = :id AND balance >= :amt
  │
  ├─ 3. Call biller (no DB transaction open; 2s connect / 5s read timeout)
  │
  └─ 4. DB transaction B: apply outcome
         SUCCESS            → SUCCESSFUL
         FAILED / 400       → FAILED + refund + ledger REFUND   (same transaction)
         PENDING            → PENDING, check again later
         5xx / timeout / ?  → UNKNOWN, check again later        (no refund)

Reconciler (every 2s): payments that are PENDING, UNKNOWN, or stuck in PROCESSING, and due
  GET /v1/payments/{requestRef}
    200 SUCCESS/FAILED/PENDING → apply as above
    404 (biller never recorded it) → re-POST with the SAME requestRef
                                     (if it actually landed meanwhile, the biller answers 409, not a double charge)
    5xx / timeout              → try again later
  Exponential backoff 2s → 4s → 8s … capped at 5 min; after 20 attempts → MANUAL_REVIEW
```

### Code map

```
src/main/java/com/billafrique/billpayments/
├── wallet/    Wallet, WalletTransaction (ledger), atomic debit/credit queries, controller, seeder
├── biller/    BillerClient: HTTP + timeouts; maps every response to a BillerOutcome, never throws
├── payment/   Payment entity + status machine
│              PaymentService       orchestrates steps 1–4 (deliberately not @Transactional)
│              PaymentStateManager  the two short DB transactions
│              PaymentReconciler    resolves uncertain payments; ReconcilerScheduler runs it
└── common/    ApiExceptionHandler: errors → problem+json
```

### Tests (21)

- `PaymentFlowIntegrationTest`: full HTTP → service → H2 → WireMock-biller flows. Covers success, `FAILED` refund, biller 400 refund, insufficient funds (biller never called), validation, `PENDING`→success, `PENDING`→failed→refund, 500→404→re-submit with the same ref, timeout-but-processed (no refund, no second POST), re-submit that gets 409, giving up into `MANUAL_REVIEW`, crash recovery from a stuck `PROCESSING`, idempotent replay, idempotency-key misuse, and **10 concurrent payments against one wallet never overdrawing it**.
- `BillerClientTest`: classification of every biller response, including HTML error pages, unknown statuses, empty bodies, read timeouts and connection refused, all of which map to `UNKNOWN`, never `FAILED`.

The scheduler is turned off in tests; tests call the reconciler directly, so nothing depends on timing.

---

## Assumptions

1. **Amounts are in Naira** (single currency, NGN) with up to 2 decimal places and a minimum of ₦1.00. They are stored as `BigDecimal` (never `double`) and sent to the biller as a JSON number, as in its example.
2. **No authentication.** The caller passes `walletId`. In production the wallet would come from the authenticated customer, never from the request body.
3. **`billerCode` is not checked against a catalogue.** Only its format is validated. The biller is the source of truth: if it rejects the request (400), the customer is refunded.
4. **A biller 404 on the status check means it never processed the payment** ("no record of it", per its docs). That's what makes re-submitting safe. Because the retry reuses the same `requestRef`, the biller's 409 protects against the case where the original was merely slow to land.
5. **A biller 400 means nothing was processed**, so refunding is safe.
6. **A 409 on our first attempt shouldn't happen** (every payment gets a fresh, unique `requestRef`). If it does, it's treated as "unknown" and resolved via the status check rather than guessed.
7. **Anything unexpected is treated as unknown, never as failure.** That covers unrecognised status values, unreadable bodies, other HTTP codes and network errors. Wrongly refunding loses money; wrongly waiting only delays.
8. The client sends an `Idempotency-Key` (e.g. a UUID generated when the user taps "Pay"). Keys never expire in this version.
9. Exposing the internal statuses (`UNKNOWN`, `PROCESSING`) to clients is fine for this exercise. A customer-facing app would probably show all three as "Processing".

## Trade-offs

| Decision | Why | Cost |
|---|---|---|
| **Debit before calling the biller** (reserve funds first) | The customer can never get value without paying, and two concurrent payments can't both spend the same balance. | A failed payment needs a refund step. |
| **Atomic conditional `UPDATE` for the debit** instead of read-modify-write or row locks | One statement checks and debits, so there's no race and no lock held across code. A test proves 10 concurrent payments never overdraw the wallet. | Logic lives partly in SQL. |
| **Biller call outside any DB transaction** | Never hold a DB connection or lock while waiting up to 5s on a third party. | Needs two transactions and a way to recover if we crash between them (the reconciler picks up stale `PROCESSING` payments). |
| **No refund on 5xx/timeout; reconcile instead** | The biller's docs say a 5xx "may or may not have been processed". Case 9 proves a timeout can be a success. | The customer's money is held for seconds to minutes while we find out. |
| **Synchronous first attempt + async reconciler** | Most payments get a final answer in the same request (`201`); only uncertain ones return `202`. | Request latency includes the biller call (bounded by the 5s timeout). A fully async design (always `202` + queue) scales better under biller slowness. |
| **Polling reconciler** (`@Scheduled`) | Simple, needs no infrastructure, and the biller offers no webhooks. | Polling cost; not multi-instance safe as-is (see below). |
| **Balance column + append-only ledger** | Fast balance reads, plus an audit trail that explains every naira. | Two writes per movement (kept in the same transaction). |
| **Optimistic locking (`@Version`) on payments + "final states are never touched again"** | If the request thread and the reconciler race, one update fails cleanly, and a refund can never happen twice. | The loser has to re-read (handled). |
| **In-memory H2, Hibernate-generated schema** | Zero setup for reviewers. | Data is lost on restart. Real crash recovery needs a persistent DB (it's a config change). |
| **`Idempotency-Key` required** | Double-taps and client retries are the most common cause of double charges. | Clients must send a header. |

## What I'd do with more time

- **PostgreSQL + Flyway migrations**, and Testcontainers for tests against the real database.
- **Make the reconciler multi-instance safe** with `SELECT … FOR UPDATE SKIP LOCKED` or ShedLock, so two app instances don't check the same payment. Optimistic locking already prevents double-applying an outcome; this would remove the duplicate work.
- **Transactional outbox + queue** (e.g. Kafka or SQS) for biller calls, so a crash between "debit" and "call biller" is recovered immediately rather than after a timeout, and so biller slowness doesn't tie up web threads.
- **Circuit breaker and bulkhead** (Resilience4j) around the biller, so that when it's down we fail fast or queue instead of piling up 5s timeouts.
- **Observability:** metrics per outcome, reconciliation lag and `MANUAL_REVIEW` counts with alerts; correlation IDs in logs; a full audit log of every biller request and response.
- **Ops tooling:** an admin endpoint to resolve `MANUAL_REVIEW` payments (confirm or refund) with an audit trail, plus daily settlement reconciliation against the biller's reports.
- **Product rules:** auth and wallet ownership, a biller catalogue with per-biller validation (meter numbers, smartcard numbers, min/max amounts), per-customer limits, rate limiting, and customer notifications when a pending payment completes.
- **Idempotency key scoping and expiry** (per customer, e.g. 24h), and storing a hash of the request rather than comparing fields.
- Store amounts as integer **kobo** if the wider platform does, and add multi-currency if needed.

## Setup notes

The mock biller ran first time with `docker compose up -d` (Option A). No setup problems.
