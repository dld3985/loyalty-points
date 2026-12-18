# Observability: errors, logs, and what to alert on

What a caller is told when something fails, what an operator is told about the same failure,
and how the two are joined. Everything on this page was measured on 2026-12-17 against the
tests and the local Compose stack unless it says otherwise.

**Limits, stated first.** The service writes logs; nothing in this repository collects them,
stores them or evaluates an alert. There is no metrics endpoint and no tracing. That was
decided on 2026-12-17: monitoring and alerting are stubbed for this delivery, not built. The
alert conditions below are written against log fields and have never been run in an alerting
system; the same conditions are in `deploy/monitoring/alert-rules.stub.yaml` as data, a file
nothing loads.

## Two views of one failure

| | The caller | The operator |
|---|---|---|
| Where | Response body and headers | One log event on the `com.loyaltypoints.problem` logger |
| What | RFC 9457 problem document: `type`, `title`, `status`, `detail`, stable `code`, `correlationId` | The same `code` and `correlationId`, plus route, internal cause, database state, customer reference and, for server faults, the stack trace |
| Never contains | Class names, SQL, stack traces, server software, which dependency failed | The customer id, request or response bodies, secrets, database row values |

The join is the correlation id. It is in the `X-Correlation-Id` header of every response and in
the `correlationId` field of every problem document and every log line the request produced.
A caller may supply one (8 to 64 letters, digits, `.`, `_` or `-`); anything else is ignored
and one is generated.

This holds for every way a request can fail, each covered by a test:

| Where the failure happens | Example | Handled by |
|---|---|---|
| A loyalty rule | Too few points, unknown customer, invalid field | `ApiExceptionHandler` |
| The web framework | Unreadable JSON, wrong method, wrong media type, no such route | `ApiExceptionHandler` |
| The database | Lock wait, statement timeout, outage | `ApiExceptionHandler`, as `503` with `Retry-After` |
| A servlet filter, or while writing the response | Anything thrown outside Spring MVC | `CorrelationFilter`, handed to the same handler |
| The container's error dispatch | A component calling `sendError` | `FallbackErrorController` |
| The servlet container, before any application code | Encoded NUL or slash in the path, illegal characters, oversized headers | `ContainerErrors` |

## Log format

One JSON object per line on standard output, Elastic Common Schema field names.

| Field | Meaning |
|---|---|
| `@timestamp`, `log.level`, `log.logger`, `message` | When, how serious, which component, constant text |
| `service.name`, `service.version` | `loyalty-points` and the build version |
| `service.environment` | `LOYALTY_ENVIRONMENT`; `unspecified` if not set, `local` in Compose |
| `service.node.name` | The instance: the container host name (`HOSTNAME`); absent if not set |
| `correlationId` | The request. Present on every line written while a request is handled |
| `loyalty.customer_ref` | The customer the route addresses, as a keyed reference (below). Absent on routes that address no customer and on requests that matched no route |
| `loyalty.event` | What happened, from the fixed list below |
| `loyalty.error_code` | The public error code. On the problem event and on the access line of the same request |
| `loyalty.error_cause` | Why, in a form that is never sent to the caller (below) |
| `loyalty.db_sqlstate` | The PostgreSQL SQLSTATE when the database is behind the failure |
| `http.request.method`, `http.route`, `http.response.status_code` | The route is the template, such as `/api/v1/customers/{customerId}/balance`, or `unmatched`. Never the raw path |
| `event.duration_ms` | Access line only: time to serve the request |
| `loyalty.purchase_id`, `loyalty.redemption_id`, `loyalty.refund_id`, `loyalty.reward`, `loyalty.points` | What a business event concerned |
| `loyalty.debt_points` | On `refund_recorded`: points this refund left owing. On `debt_repaid`: points still owed afterwards |
| `error.type`, `error.message`, `error.stack_trace` | Server faults only (5xx) |

In the code, every one of these names, the events below and the fixed causes are constants
in one class, `LogFields`. A build rule refuses a field name typed anywhere else, so a name
on this page cannot drift from the one a search or an alert looks for without that class
changing.

### Events

| `loyalty.event` | Logger | Level | When |
|---|---|---|---|
| (none; message `request completed`) | `com.loyaltypoints.access` | INFO | Once for every request that reached the application |
| `purchase_recorded` | `...service.PurchaseService` | INFO | A purchase was stored |
| `purchase_replayed` | `...service.PurchaseService` | INFO | An identical purchase was sent again; nothing changed |
| `reward_redeemed` | `...service.RedemptionService` | INFO | Points were spent |
| `redemption_replayed` | `...service.RedemptionService` | INFO | The same redemption was sent again; nothing changed |
| `refund_recorded` | `...service.RefundService` | INFO | All or part of a purchase was refunded; `loyalty.points` is what was reversed |
| `refund_replayed` | `...service.RefundService` | INFO | The same refund was sent again; nothing changed |
| `debt_repaid` | `...service.PointsAccount` | INFO | Available points went to paying off points owed, usually within a purchase |
| `request_refused` | `com.loyaltypoints.problem` | INFO, or WARN for `UNAUTHENTICATED` and `FORBIDDEN` | The service declined the request (4xx). No stack trace: the exception text of a refused request can repeat what the caller sent |
| `request_failed` | `com.loyaltypoints.problem` | ERROR, or WARN for `database_busy` | The service could not complete the request (5xx). Stack trace attached |

A request the servlet container refuses never reaches the access log; its `request_refused`
event is its only line.

The migration job writes `catalog_applied` when it has brought the reward catalog into line
with the program's configuration, with `loyalty.rewards_configured` and
`loyalty.rewards_retired`. A reward retired that nobody meant to drop shows up there.

The sample-data job is a separate process with its own log (`docker compose logs seed`). It
writes `sample_data_recorded` with `loyalty.sample_customers` when it finishes, and the same
`purchase_recorded`, `reward_redeemed` and `refund_recorded` events the service writes,
because it runs the same operations. Two things differ: those events carry no
`loyalty.customer_ref`, since no request addressed a customer, and their `@timestamp` is when
the job ran, not the earlier time the purchase is recorded as having happened.

Reading a balance, a tier or a history writes no event of its own. Its access line has the
route, the status, the duration and the customer's reference, which is enough to see who
was read and how often. A request for the customer list has no customer reference: it
addresses no one customer. Where the list is switched off, the request is a
`request_refused` with `NOT_FOUND`, like any unknown route.

### Error codes

| Code | Status | Level | Notes |
|---|---|---|---|
| `VALIDATION_FAILED` | 400 | INFO | A field broke a rule; the response names the field |
| `MALFORMED_REQUEST` | 400 | INFO | Cause is the rejecting exception's class, or `container_status_<n>` when the container refused it |
| `IDEMPOTENCY_KEY_REQUIRED` | 400 | INFO | |
| `UNAUTHENTICATED` | 401 | WARN | Only when an access policy is installed |
| `FORBIDDEN` | 403 | WARN | Only when an access policy is installed |
| `NOT_FOUND` | 404 | INFO | No such route |
| `CUSTOMER_NOT_FOUND`, `REWARD_NOT_FOUND`, `PURCHASE_NOT_FOUND` | 404 | INFO | The last also when the purchase is another customer's |
| `METHOD_NOT_ALLOWED`, `NOT_ACCEPTABLE` | 405, 406 | INFO | |
| `PURCHASE_CONFLICT`, `REFUND_CONFLICT`, `IDEMPOTENCY_KEY_CONFLICT` | 409 | INFO | A caller reused an id with different content: usually a defect in the caller |
| `INSUFFICIENT_POINTS`, `REWARD_UNAVAILABLE`, `REFUND_EXCEEDS_PURCHASE` | 409 | INFO | Ordinary business refusals |
| `PAYLOAD_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE` | 413, 415 | INFO | |
| `CURRENCY_NOT_SUPPORTED` | 422 | INFO | |
| `INTERNAL_ERROR` | 500 | ERROR | A defect. Cause is the exception's class. At WARN in two cases that are usually the caller's doing: `client_disconnected` and `response_already_committed` |
| `SERVICE_UNAVAILABLE` | 503 | WARN or ERROR | `database_busy` (WARN) or `database_unreachable` (ERROR). Sent with `Retry-After`: one second, unless the deployment sets another |

`loyalty.error_cause` values other than a class name:

| Value | Meaning |
|---|---|
| `database_busy` | Contention that is expected to pass: lock wait (`55P03`), statement timeout (`57014`), serialization failure (`40001`), deadlock (`40P01`) |
| `database_unreachable` | No connection could be had, or the server went away: SQLSTATE class `08`, `53` or `57`, the pool timing out, or a commit or rollback failing with no SQLSTATE at all |
| `container_status_<n>` | The servlet container refused the request with status `n` before the application saw it |
| `error_dispatch` | The failure arrived through the container's error page |
| `client_disconnected` | The caller hung up before it could be answered. Logged at WARN: nothing is wrong with the service. No problem document is written, because nobody is left to read it |
| `response_already_committed` | The failure came after part of the response had been sent, usually because the caller hung up. Logged at WARN; see "A failure after the response has started" |

### A failure after the response has started

Once the status line and part of the body have been sent, they cannot be taken back, and no
problem document can follow them. What happens instead, whether the failure is raised in a
filter or inside a controller:

- The connection is closed without the body being finished, so a caller sees a truncated
  response, not a complete one.
- One `request_failed` event is written at WARN with `loyalty.error_code` =
  `INTERNAL_ERROR`, `loyalty.error_cause` = `response_already_committed`, and the stack
  trace. Its `http.response.status_code` is **the status the caller received**, usually
  `200`, not `500`. The access line for the request carries the same status and the same
  `loyalty.error_code`.
- A dashboard that counts failures by status code therefore does not see these. Count them
  by `loyalty.error_cause`.
- The servlet container writes one line of its own for the same failure: ERROR, logger
  `org.apache.catalina.core.ContainerBase...[dispatcherServlet]`, message beginning
  `Servlet.service() for servlet`, with the stack trace and **without** a `correlationId`.
  It is the only line this service is known to write about a request that cannot be found
  by that request's id. An alert on level alone counts the failure twice.

It is WARN because the usual cause is a caller that hung up while the answer was being
written. A defect that throws after writing looks the same; the stack trace tells them apart.

## Following a customer without logging who they are

The customer id is never written to a log, for three reasons:

- **Logs travel further than the database.** They are read by support and operations,
  shipped to a log platform, pasted into tickets and kept on a schedule of their own. The
  database sits behind two roles and no published port; a log line has none of that once
  it leaves the service.
- **The service cannot know what an id is.** It is whatever the calling system sends: an
  internal number for one company, a card or telephone number for another. A service meant
  for any company has to treat it as personal data.
- **A plain hash would not hide it.** Ids are short and guessable, so an unkeyed hash is
  undone by hashing every likely id. A key is what prevents that.

In its place every line
carries `loyalty.customer_ref`: the first 12 bytes, in lower-case hex, of the HMAC-SHA-256 of
the customer id under the key `loyalty.logging.customer-ref-key`.

- The same customer always has the same reference, so their activity can be searched,
  counted and alerted on.
- A reference cannot be turned back into an id. Without the key it cannot be guessed either,
  even for a short or predictable id.
- Someone who holds the key and already knows a customer id can compute the reference, which
  is how support finds a named customer's requests:

  ```powershell
  $key = Get-Content -Raw secrets\loyalty.logging.customer-ref-key
  $mac = New-Object Security.Cryptography.HMACSHA256 (,[Text.Encoding]::UTF8.GetBytes($key))
  (-join ($mac.ComputeHash([Text.Encoding]::UTF8.GetBytes('alice')) | ForEach-Object { $_.ToString('x2') })).Substring(0, 24)
  ```

  Run from the repository root against the deployed stack, this matched the logged value.
  Any HMAC-SHA-256 tool gives the same answer; no other tool was tried.
- **The key is a secret** of at least 32 characters. The service refuses to start without it. The
  one-shot jobs answer no requests and are not given it.
  Whoever can read it can test whether a given customer id appears in the logs.
- **Changing the key changes every reference.** History before and after a rotation cannot be
  joined. No rotation procedure exists.

Other ids in the logs: `loyalty.purchase_id` and `loyalty.refund_id` are the caller's own
ids, written as sent; `loyalty.redemption_id` is the database id of the redemption. All lead
to the customer through the database, for someone with database access. Whether a purchase
or refund id counts as personal data depends on how the calling system forms it; that has
not been decided.

## What to alert on

Conditions, not thresholds: no baseline exists to set thresholds from.

| Condition | Suggested response | Why |
|---|---|---|
| Any `request_failed` with `loyalty.error_code` = `INTERNAL_ERROR` | Investigate each one | A defect. The stack trace is on the event |
| `loyalty.error_cause` = `database_unreachable` | Page | The database is down or refusing connections. Every request fails until it returns |
| `loyalty.error_cause` = `database_busy`, sustained | Ticket | Contention: a slow statement, or one busy customer id queuing behind its own lock |
| `request_refused` with `UNAUTHENTICATED` or `FORBIDDEN`, grouped by `loyalty.customer_ref` | Security review | Someone trying a customer that is not theirs. Meaningful only once an access policy exists |
| `loyalty.error_cause` starting `container_status_` , rising | Security review | Malformed requests are what scanners send |
| `PURCHASE_CONFLICT`, `REFUND_CONFLICT` or `IDEMPOTENCY_KEY_CONFLICT`, rising | Tell the calling team | A caller is reusing ids |
| `refund_recorded` with `loyalty.debt_points` above zero, rising | Review | Purchases being refunded after their points were spent |
| `event.duration_ms` on the access line, by `http.route` | Dashboard | The only latency signal there is |
| Message `Authentication is DISABLED` where `service.environment` is not `local` | Page | The service is running without authentication somewhere it should not be |
| Message `Sample data is ON` where `service.environment` is not `local` | Page | Invented customers are being written into a database that should hold only real ones. Written by the sample-data job, at WARN |
| Message `The customer list is ENABLED` where `service.environment` is not `local` | Page | Every customer id can be listed by whoever can reach the service. Written once, at startup, at WARN |
| Access lines with `http.route` = `/api/v1/customers`, rising | Security review | Someone is walking the list of customers. Meaningful wherever the list is on |

During a database outage the connection pool and the transaction manager also write WARN and
ERROR lines of their own. They carry the same `correlationId`. Alerting on the
`com.loyaltypoints.problem` logger rather than on level alone avoids counting one failure twice.

### Health endpoints during a database outage

Measured by stopping the database container:

| Endpoint | Result |
|---|---|
| `/actuator/health` | `503`, `DOWN` |
| `/actuator/health/readiness` | `200`, `UP` |
| `/actuator/health/liveness` | `200`, `UP` |

Readiness does not include the database, which is the framework's default, and that was
confirmed as the intended behaviour on 2026-12-17. With one database behind every instance,
including it would take every instance out of rotation at once, and callers would get the
load balancer's error instead of this service's `503` with `Retry-After`. A new instance
still cannot become ready without the database: it reads its rules from it at startup and
refuses to start otherwise. The Compose health check uses readiness, so the container stays
"healthy" while every request returns `503`; monitor `/actuator/health` to see the dependency.

## What is deliberately not logged

- The customer id, the raw path and the query string.
- A second line for the same refusal. The framework writes one of its own, at WARN, for a
  request with a method the route does not support (logger
  `org.springframework.web.servlet.PageNotFound`). That logger is switched off: the
  service's `request_refused` event already records it, once, at INFO.
- Request and response bodies, and request headers, including `Idempotency-Key`.
- Secrets. Configuration errors name the setting and never print its value.
- Row values from database errors. PostgreSQL attaches them to an error's detail
  ("Key (customer_id)=(...) already exists"); the driver is told to drop that detail. The
  database server's own log still has it.
- The client address and user agent. Behind the proxy the address seen is the proxy's, and
  both are personal data. Logging them is a decision to take when the service is exposed.

## Known gaps

- A 5xx event includes the exception's message. PostgreSQL's primary message, unlike its
  detail, can quote a value in rare cases (an invalid-input error, for example). Input is
  validated before it reaches SQL and no such line was seen, but nothing prevents it.
- A request that matches a customer route only by path but fails on method or media type
  (`405`, `415`) has no `loyalty.customer_ref`: the route was never matched.
- The authenticated caller is not logged because there is no authentication. When an
  `AccessPolicy` is added, the caller's identity needs its own field.
- No metrics, no tracing, no log shipping, no retention policy, no deployed alert: stubbed by
  decision, see the top of this page.
- The refund, tier and debt events were read in the deployed log by hand. No test asserts
  their fields, unlike the purchase, refusal and failure events.
- The servlet container's own line for a failure after the response has started has no
  correlation id (above). Giving it one would mean keeping the request's logging context
  alive after the request has left the application; that was not done.
