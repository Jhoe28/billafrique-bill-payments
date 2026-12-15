#!/usr/bin/env bash
# End-to-end demo against the REAL mock biller.
# Prereqs: mock biller running on :8089 and this service running on :8080 (fresh start).
# The mock biller picks its behaviour from the LAST DIGIT of customerId:
#   0-5 SUCCESS | 6 FAILED | 7 PENDING (then SUCCESS ~10s later)
#   8 HTTP 500, not recorded (a retry succeeds) | 9 HTTP 504 after 2s, but actually processed
set -euo pipefail
API=${API:-http://localhost:8080/api/v1}
WALLET=${WALLET:-1}

pay() { # $1 customerId, $2 amount, $3 label
  echo
  echo "=== $3 (customerId $1, amount $2)"
  curl -s -w "\n  -> HTTP %{http_code}\n" -X POST "$API/payments" \
    -H "Content-Type: application/json" -H "Idempotency-Key: demo-$1-$RANDOM$RANDOM" \
    -d "{\"walletId\": $WALLET, \"billerCode\": \"MTN-AIRTIME\", \"customerId\": \"$1\", \"amount\": $2}"
}
balance() { echo; echo "--- wallet $WALLET:"; curl -s "$API/wallets/$WALLET"; echo; }

balance
pay 08031234561 500  "SUCCESS"
pay 08031234566 300  "FAILED -> refunded"
pay 08031234577 200  "PENDING -> reconciler resolves"
pay 08031234568 100  "500 not recorded -> reconciler re-submits same requestRef"
pay 08031234569 400  "504 timeout but processed -> reconciler confirms, NO refund"
balance

echo; echo "... waiting 15s for the reconciler ..."; sleep 15

echo; echo "--- final ledger (newest first):"
curl -s "$API/wallets/$WALLET/transactions"; echo
balance
echo "Expected final balance for a fresh wallet 1: 50000 - 500 - 200 - 100 - 400 = 48800.00"
