# Try the demo

Three ways to use the running stack: the Swagger UI page, the browser's developer console,
and `curl`. Start the stack first: [README](../README.md#quick-start).

## The sample customers

Five sample customers are already there. The stack records them when it starts, so there
is something to look at before you record anything yourself. Put one of their ids in
`customerId` under *History*, *Balance and tier*, or any other operation.

| Customer | Who they are | What to look at |
|---|---|---|
| `sample-ava` | Just joined: two small purchases and a first coffee | Balance of 10; no tier yet |
| `sample-ben` | A regular: four purchases over seven months, two rewards | Silver; 309 points; redemptions that drew on the oldest points first |
| `sample-cara` | A big spender: three large purchases inside a year | Platinum; 4,790 points; nothing further to qualify for |
| `sample-dev` | Returned a purchase after spending its points | Nothing available, 220 owed; the debt view shows 300 owed and 80 since repaid |
| `sample-eli` | Earned 5,200 points over a year ago and used 150 of them | A grant marked EXPIRED with 5,050 lost; 150 available; a part refund; the tier gone |

They are ordinary customers: you can buy, redeem and refund as any of them. They were made
by the service's own operations with a clock set back, not by writing rows, so every rule
applies to them, and points earned over a year ago have really expired. Their dates are
relative to the day the stack first recorded them.

## In a browser

Open `http://127.0.0.1:18081` (the start command does this for you). For each operation,
top to bottom, press *Execute*; the example values are already filled in and tell one
story. Any of them can be changed first: another customer, another amount, another reward.

| Step | Operation | What it shows |
|---|---|---|
| 1 | Record a purchase (620.00) | 620 points earned, with their expiry |
| 2 | Balance | 620 available, nothing owed |
| 3 | Tier | Silver, and 1,380 more for Gold |
| 4 | List rewards | The catalog and its costs |
| 5 | Redeem a reward (`tote-bag`, the one offered first) | 300 spent, 320 left |
| 6 | Refund the purchase in full | 620 reversed: 320 taken back from the purchase, 300 already spent and now owed |
| 7 | Balance again | 0 available, 300 owed, net -300 |
| 8 | Tier again | No tier: the refunded purchase no longer counts |
| 9 | Redeem again (choose *A second redemption* for the `Idempotency-Key`) | `409 INSUFFICIENT_POINTS`, as a problem document |
| 10 | Press *Execute* on step 1 a second time | `200` and `replayed: true`: nothing is earned twice |
| 11 | History: activity | The three changes to the customer's points, newest first, each in a sentence |
| 12 | History: grants of points | The one grant: 620 granted, none left, 300 redeemed, 320 taken back by the refund |
| 13 | History: debt | 300 owed, and the refund that left it owing |
| 14 | Customers: list | `demo-1`, and every other customer you have created |

**Choosing a reward.** A redemption names its reward in its JSON body, and the page shows a
body as one box of text, not as a field for each value. Above that box, *Examples* lists
the rewards of the example program with their costs; choosing one fills the box in. A code
from *List rewards* can also be typed there.

**The `Idempotency-Key`** has a field of its own because it is a header. It is the
caller's own id for the redemption, and what makes a retry safe: send the same key with
the same reward again and nothing more is spent. Each new redemption needs a new key. Its
*Examples* list offers three, and any text can be typed instead.

## Seeing the data

Everything recorded for a customer can be read back under *History*,
newest first, 50 records at a time: the activity, and then the same history one kind of
record at a time (purchases, grants of points, redemptions, refunds, debt). *Customers*
lists every customer id, so a customer made earlier can be found again. Reading changes nothing.

The example values work once, because purchase and refund ids are unique across all
customers. For another run change the customer id, `order-5001` and `refund-5001`, or start
from nothing with `docker compose down -v` and the start command, which records the five
sample customers afresh.

What is recorded stays recorded. Customers, points, debts and tiers are in the database
volume: they survive a page reload, a restart, and `docker compose down` followed by a
start. Only `down -v` removes them. The page itself keeps nothing: a reload puts the example
values back, and the customer you were working with is found again by typing their id.

## From the browser's developer console

The same operations as calls you type, with every request visible in the browser's own
tools. Nothing is installed: the console is part of the browser.

1. Open the Swagger UI page, `http://127.0.0.1:18081`, and press **F12** (or open the
   developer tools from the browser's menu). Choose the **Console** tab.
2. Paste this once. A browser may first ask you to type `allow pasting`.

   ```js
   window.loyalty = async (method, path, body, idempotencyKey) => {
     const headers = {};
     if (body) headers['Content-Type'] = 'application/json';
     if (idempotencyKey) headers['Idempotency-Key'] = idempotencyKey;
     const response = await fetch('/api/v1' + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
     console.log(method, path, '->', response.status, 'correlation id', response.headers.get('X-Correlation-Id'));
     return response.json();
   };
   ```

3. Run the steps one line at a time. Each prints the status and the correlation id, then
   the answer as an object you can open.

   ```js
   await loyalty('GET', '/program')
   await loyalty('POST', '/customers/console-1/purchases', { purchaseId: 'order-9001', amount: 620.00, currency: 'USD' })
   await loyalty('GET', '/customers/console-1/balance')    // 620 available
   await loyalty('GET', '/customers/console-1/tier')       // Silver; 1,380 more for Gold
   await loyalty('GET', '/rewards')
   await loyalty('POST', '/customers/console-1/redemptions', { rewardCode: 'tote-bag' }, 'redeem-9001')    // 300 spent, 320 left
   await loyalty('POST', '/customers/console-1/purchases/order-9001/refunds', { refundId: 'refund-9001', amount: 620.00, currency: 'USD' })
   await loyalty('GET', '/customers/console-1/balance')    // 0 available, 300 owed, net -300
   await loyalty('GET', '/customers/console-1/tier')       // no tier: the refunded purchase no longer counts
   await loyalty('POST', '/customers/console-1/redemptions', { rewardCode: 'tote-bag' }, 'redeem-9002')    // 409 INSUFFICIENT_POINTS
   await loyalty('POST', '/customers/console-1/purchases', { purchaseId: 'order-9001', amount: 620.00, currency: 'USD' })    // 200, replayed: true
   await loyalty('GET', '/customers/console-1/activity')   // also: /purchases /grants /redemptions /refunds /debt
   await loyalty('GET', '/customers/sample-eli/grants')    // a sample customer: one grant EXPIRED
   await loyalty('GET', '/customers')
   ```

What to look at while doing it:

- **The Console.** A refusal is an answer like any other: the `409` returns a problem
  document with its `code`, `detail` and `correlationId`. For any refusal the browser adds
  a red "Failed to load resource" line of its own; that is the browser, not a fault.
- **The Network tab.** Every call is listed with its request, status, timing and response
  headers, `X-Correlation-Id` among them. That id finds the same request in the service's
  log: `docker compose logs app | grep <id>`, or in PowerShell
  `docker compose logs app | Select-String <id>`.
- **Other values.** The arguments are plain values: another customer id, amount or reward
  code. As on the Swagger UI page, a purchase id, a refund id and a redemption key work
  once; change them for another run.

This works from the Swagger UI page because the page and the API are served from one
origin. From a page on any other site the browser refuses the call: the API allows no
cross-origin caller.

## With curl
## With curl

For a POSIX shell. In Windows PowerShell the quoting of the JSON bodies does not survive;
use the Swagger UI page or the developer console there.

```
curl -X POST http://127.0.0.1:18080/api/v1/customers/alice/purchases \
     -H "Content-Type: application/json" \
     -d '{"purchaseId":"order-123","amount":50.99,"currency":"USD"}'
# 201 {"purchaseId":"order-123","customerId":"alice","amount":50.99,"currency":"USD",
#      "pointsEarned":50,"earnRule":"FLOOR_PER_PURCHASE/1-per-USD/v1",
#      "recordedAt":"...","expiresAt":"...","expiryPolicy":{...},"pointsAppliedToDebt":0,"replayed":false}

curl http://127.0.0.1:18080/api/v1/customers/alice/balance
# 200 {"customerId":"alice","availablePoints":50,"debtPoints":0,"netPoints":50,"asOf":"...",
#      "nextExpiry":{"points":50,"expiresAt":"..."}}

curl http://127.0.0.1:18080/api/v1/rewards
# 200 {"items":[{"code":"free-coffee","name":"Free coffee","costPoints":50}, ...]}

curl -X POST http://127.0.0.1:18080/api/v1/customers/alice/redemptions \
     -H "Content-Type: application/json" -H "Idempotency-Key: redeem-0001" \
     -d '{"rewardCode":"free-coffee"}'
# 201 {"redemptionId":1,"rewardCode":"free-coffee","pointsSpent":50,"allocations":[...],"availablePoints":0,"replayed":false}

curl "http://127.0.0.1:18080/api/v1/customers/alice/activity?limit=10"
# 200 {"customerId":"alice","asOf":"...","items":[
#       {"entryId":2,"type":"REDEEM","points":-50,"createdAt":"...","description":"Spent 50 points on Free coffee (free-coffee)",
#        "redemption":{"redemptionId":1,"rewardCode":"free-coffee","rewardName":"Free coffee"}},
#       {"entryId":1,"type":"EARN","points":50,"createdAt":"...","description":"Earned 50 points on purchase order-123 (50.99 USD)",
#        "purchase":{"purchaseId":"order-123","amount":50.99,"currency":"USD"}}]}
#     Also: /purchases /grants /redemptions /refunds /debt, and /api/v1/customers

curl http://127.0.0.1:18080/api/v1/customers/alice/tier
# 200 {"customerId":"alice","qualifyingPoints":50,"qualifyingSince":"...","asOf":"...",
#      "nextTier":{"tier":"Silver","pointsNeeded":450}}       (no "tier" yet: below the lowest)

curl -X POST http://127.0.0.1:18080/api/v1/customers/alice/purchases/order-123/refunds \
     -H "Content-Type: application/json" \
     -d '{"refundId":"refund-123","amount":50.99,"currency":"USD"}'
# 201 {"refundId":"refund-123","purchaseId":"order-123","amount":50.99,"refundedTotal":50.99,"purchaseAmount":50.99,
#      "pointsReversed":50,"breakdown":{"fromThisPurchase":0,"alreadyExpired":0,"fromOtherPoints":0,"addedToDebt":50},
#      "availablePoints":0,"debtPoints":50,"refundedAt":"...","replayed":false}
```

In that last answer the 50 points had already been spent on the coffee, so the refund leaves
the customer owing them. The balance then reads `availablePoints` 0, `debtPoints` 50,
`netPoints` -50, and the next purchase pays the debt before its points can be spent.

Repeating a purchase with the same `purchaseId`, a refund with the same `refundId`, or a
redemption with the same `Idempotency-Key`, returns the original result with `200` and
changes nothing. Errors are RFC 9457 problem documents with a stable `code`, for example
`409 INSUFFICIENT_POINTS`, and a `correlationId` that is also in the `X-Correlation-Id`
header of every response. The document never carries internal detail; the detail is in the
service's log under that id. A busy or unreachable database is `503 SERVICE_UNAVAILABLE`
with `Retry-After`, and the request can simply be repeated.

Full description: [openapi.yaml](openapi.yaml). What is logged and what to alert
on: [observability.md](observability.md).
