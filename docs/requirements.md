# loyalty-points: requirements and acceptance

What was asked for, what was decided, and how each requirement is checked. Earning, balance,
redemption and expiry came first; refunds, tiers and a page for trying the API were added
after.

## 1. Identity and outcome

- **Project:** `loyalty-points`, backend for a retail loyalty program.
- **User story:** As a retail customer, I want to earn points on purchases, see my balance and
  redeem rewards, so that my spending is rewarded and old points cannot be misused.
- **Outcome:** a customer can make a purchase and earn points, check the balance, and redeem
  points for a reward, with expired points never counted or spent. A purchase can be refunded
  and its points taken back, and a customer's spending earns a tier.

## 2. Scope and exclusions

| Tier | Item | Status |
|---|---|---|
| Required | Earn, balance, reward catalog, redeem, expiry | Built and verified |
| Stretch | Consume points closest to expiry first | Built with redemption (decided up front) |
| Extended | Tier status, with the program's own tiers (Silver / Gold / Platinum in the example) | Built and verified |
| Extended | Refunds with signed ledger and explicit debt | Built and verified |
| Stretch | Run and test the demonstration from a developer console | Instructions for the browser's developer console, verified. A command-line client was first built from a misreading of this item, and removed |
| Demonstration | Swagger UI page for trying every operation | Built; tried once by hand in a browser |
| Documentation | A design section in the README that covers the full data model | Written: every table, how they relate, and what is worked out instead of stored. Column by column in [data-model.md](data-model.md), compared with the running database |
| Operations | Log collection, metrics, alerting | Stubbed by decision: the rules are written down, nothing runs them |

Out of scope by instruction: a product frontend (the Swagger UI page is a developer's tool, not
one); authentication (an extension point is provided and tested, behind a flag that is off).

## 3. Rules and decisions

Decided by the builder on 2026-12-17 and 18:

| Topic | Decision |
|---|---|
| Earning | 1 point per whole currency unit, **rounded down per purchase**; amount and rule id stored |
| Currency | One currency per deployment, configurable, default USD; other currencies refused, never converted |
| Expiry default | 12 calendar months, **usable through the end of that day** (UTC) |
| Exception granted | End-of-day lets points be used up to 24 h past the strict 12-month instant; accepted explicitly |
| Other offerings | 12 calendar months at the same instant; exactly 365 days. Selectable by configuration |
| Time zone | UTC by default, configurable |
| 29 February | Clamp to 28 February by default; roll forward to 1 March as an option |
| Policy change | Prospective by default (earned points keep their expiry); retroactive as an option |
| Expiry clock | Starts at server time when the purchase is recorded; caller's purchase time is audit only |
| Redemption order | Closest to expiry first, then oldest, then lowest id |
| Refund debt | Signed net balance with debt shown separately; future earnings offset debt |
| Partial refunds | Allowed, any number, up to the purchase amount. A purchase is worth the points its amount net of refunds would earn: 50.99 earned 50; refund 0.99 and nothing is reversed; refund 1.00 and 1 point is |
| Refund, points unspent | Taken back from the purchase's own points first |
| Refund, points spent | The rest is taken from the customer's other available points, closest to expiry first; what is still missing becomes debt |
| Refund, points expired unused | Nothing is owed for them |
| Tier basis | Points earned in the last 12 months, less points reversed by refunds. Status only: a tier does not change earning |
| Tiers | The program's own: any number of tiers, by any names, set in its configuration. The example program has Silver from 500, Gold from 2,000 and Platinum from 5,000, and no tier below 500 |
| Developer console | The demonstration can be run and tested from the browser's developer console, with instructions. There is no command-line client: one was built by misreading this, and removed on 2026-12-18 |
| Readiness probe | Stays UP during a database outage; `/actuator/health` reports DOWN. Putting the one shared database in readiness would take every instance out of rotation at once and replace the service's `503` with the load balancer's |
| Monitoring and alerting | Not built for this delivery; stubbed |
| Deferred tests | None now. A failure after the response has started, and oversized headers, were first left as disabled stubs, then completed on request: both are tests |
| Consistent code | Enforced by the build: a formatter and a style checker run first and fail it |
| Starting the stack | One command, the same on Windows, Linux and macOS, needing only Docker; it opens the Swagger UI page. Tested on Windows only: the service runs in a container, and that was judged enough |
| Seeing the data | Read-only views of what is recorded for one customer: an activity feed, which is the journal, and purchases, grants of points, redemptions, refunds and debt one kind at a time. In the API and the Swagger UI page. No views of whole tables across customers |
| Customer list | A list of every customer id, for demonstrations. Behind a setting that is off as shipped and on in the local stack |
| API model | What goes over HTTP is a model of its own, separate from what the services return, and no shortcut is left between the layers: HTTP statuses are decided in the API layer, database failures are classified in the repository layer. A demonstration, built as production code would be where that applies; parts may be stubbed or simulated |
| Sample data | Four or five generated customers with dummy data, there to view and test with whenever the stack is built and started |
| A generic service | A data service for loyalty points that any company of any type can run: customizable tiers and naming, and nothing locked into the configuration's names or values |
| Structure | Layered, kept on purpose: the service is one business area. The reasoning, and when a modular monolith would be the better choice, are in [architecture.md](architecture.md#why-layered-and-when-not) |
| One word, one name | `grant` for a batch of points with its own expiry, everywhere; a purchase's time is `recordedAt`; the rewards list is wrapped like the other lists; one suffix for what a query returns. Nothing had to be preserved, so the migrations were squashed into one baseline |
| Size | The large services and test classes are split |
| Choosing on the Swagger UI page | A redemption offers the example program's rewards, and three keys, as lists to choose from. The lists only fill in what is sent: the reward stays in the JSON body, the `Idempotency-Key` stays required, and the API is unchanged |
| Release readiness | One page lists every release checkpoint with its gate or goal, what holds it, the result and its state, the goals still to be agreed, and the work left for later: [release-readiness.md](release-readiness.md). A large change or improvement found from now on is listed there, with a `TODO` where it would attach, and not made |
| Shared components and transactions | Reviewed on 2026-12-18. Every component is a single shared instance and safe to share; nothing was changed. Each write is one transaction under the customer's lock. One defect was found and fixed: a balance read could show a moment that never existed (AC-40) |
| Session record | A copy of the working session in which the project was finished is kept in the repository, at the builder's request: [session-transcript.md](session-transcript.md). It holds what was said and one line for each command run. Private details are redacted, and the page says which |
| The journal | A transaction log: one signed line written beside every change to a customer's points. Nothing is worked out from it; balances come from the grants. It is kept for the ordered record, as a second set of books for the tests, and as the place for expiry and adjustments later. It is read through the activity. A second view of the same entries, as stored, was removed on 2026-12-18 as a duplicate |
| Program administration | By file. An administration API was considered on 2026-12-18 and not built; the file-based design stays, and such an API could be added to it later |
| Documentation | A short README that routes to one page per subject under `docs/`. Its Design section covers the full data model; each column and rule is on a page of its own |
| Purpose | A clean demonstration of what the application does, built and tested to the builder's standards, performance and security testing included |
| Secrets | Kept as designed: generated files, two database roles, a keyed customer reference in logs, and the reason for the reference written down. Each secret has one name everywhere, and each process is given only the ones it uses |
| Features not built | Each has a flag, off, and a `TODO` where it would attach |
| Unit tests of the services | Every service has unit tests of what it decides. Coverage is measured, and a floor is enforced under the unit tests of the rules and the services |
| Mocks | The application's own data is tested against the real database. Mocks stand in for the repositories in the service unit tests only; recorded as a trade-off |
| Names and constants | A last pass over folders, classes, methods and packages. Classes are named for what they hold. A name other things depend on (log fields, the API prefix, job profiles, required settings) is written once. A value someone running the service might change is a setting, not a number in the code. The data-access package is named `repository`; what surrounds every request sits apart from the controllers, in `api.http` |

Decided by the implementer, open to challenge:

- A customer is an opaque id created on first purchase. Balance or redemption for an unknown id is `404`.
- A purchase under one currency unit is recorded and earns zero points.
- The purchase id is unique across all customers and is the idempotency key for earning.
- Redemption requires an `Idempotency-Key` header, unique per customer.
- Points are usable strictly before the expiry instant.
- The program is one file, read at start, with nothing of the example in the code or the
  migrations. The service runs without it, as a program with no tiers and no rewards.
- The reward catalog is applied from the program's configuration by the migration job, as the
  schema owner. The service's own role still cannot write it. A reward dropped from the
  configuration is made inactive and kept. There is no catalog administration API.
- `tier` is absent from an answer when the customer is below the program's lowest tier, and
  in a program without tiers. There is no reserved name for "no tier" that a program's own
  tier could collide with.
- Tier names are free text, compared without regard to case for uniqueness, at most 40
  characters and 20 levels.
- `GET /api/v1/program` describes the program, so that no front end has to hold a copy.
- One component holds a customer's points for every operation that changes them
  (`PointsAccount`); purchases, redemptions and refunds no longer each reach for the grants,
  the journal and the debt.
- A database that is busy or cannot be reached is `503 SERVICE_UNAVAILABLE` with `Retry-After`,
  not `500`. The caller is not told which it was; the log is.
- Logs name a customer by a keyed reference (HMAC-SHA-256 of the id) instead of the id. This
  adds one required secret, the reference key.
- Refusals (4xx) are logged at INFO without a stack trace, access denials at WARN, server
  faults at ERROR with one, and database contention at WARN.
- The refund id is unique across all customers and is the idempotency key for a refund.
- A refund of a purchase that belongs to another customer is `404 PURCHASE_NOT_FOUND`, the
  same as a purchase that does not exist.
- A refund reduces the tier of the purchase it refunds: it counts against the 12 months in
  which the purchase was made, whenever the refund itself arrives.
- Points that went to paying off debt still count towards the tier; they were earned.
- The tier window is 12 calendar months in the expiry zone, and a purchase counts while it
  was recorded strictly less than that long ago.
- While points are owed nothing can be redeemed: any available points pay the debt first.
- The journal entry for a refund carries everything it reversed, including the part that
  became debt, so the journal total is points held less points owed.
- The formatter is palantir-java-format with no options set; the style rules are the ones in
  `config/checkstyle/checkstyle.xml`, each with its reason. The image build skips both.
- The start command opens a browser unless told not to (`--no-browser`, `-NoBrowser`).
- On Linux the generated secret files are readable by any user, inside a directory only its
  owner can enter. Containers run as other users and could not read private files.
- A failure after the response has started is logged as a warning with the status already
  sent, and the response is cut short; no error document is appended to it.
- History is read newest first, 50 records at a time unless asked otherwise and 200 at most.
  A page is continued by cursor (`nextBefore`), not by page number, so pages do not shift
  when something is recorded meanwhile. There is no total count.
- Customers are listed in id order, continued by the last id seen (`nextAfter`). A customer
  is shown as an id and the time of their first purchase; the lock counter is not shown.
- Where the customer list is off, its route answers `404 NOT_FOUND` with the same document
  as a route that does not exist, whatever page size or cursor is sent. It is not hidden:
  the route is in the API description, and a query string that cannot be parsed is still `400`.
- A query string the server cannot parse is `400 MALFORMED_REQUEST`.
- A grant of points is shown with a status: AVAILABLE, USED_UP, or EXPIRED when points were
  left in it at expiry. Its expiry is the one in force, which is the one the balance uses.
- A redemption's history shows the `Idempotency-Key` it was made under. It is the caller's
  own id, like a purchase id; sending it again only returns the original result.
- The activity carries a sentence in English for each entry, for people. The parts it is
  made from are in the entry's other fields.
- The access policy is told which route a request matched, so a policy can keep the
  customer list from a caller who may still read the rewards.
- Reading a history writes no log event of its own: the access line records the route, the
  status and the customer's keyed reference.
- One index was added for the grants view (now in the baseline schema), after its query was measured
  reading the whole table.
- The API model's classes are named for what they are (`PurchaseResponse`, `PurchaseItem`);
  the description's schema names are unchanged (`PurchaseResult`, `PurchaseRecord`), since
  renaming them would change the published contract for no caller's benefit. Each class
  names its schema, and a test compares the two field by field.
- An error code's title stays with the code in the domain: it is the code in words. Its HTTP
  status moved to the API layer.
- The API layer may ask the repository layer one thing, what kind of failure the database
  reported, and may use nothing else of it. The servlet container's types are confined to
  two classes. Both are build rules.
- There are five sample customers, `sample-ava` to `sample-eli`, one for each thing worth
  seeing: a new customer, a tier earned, the top tier, debt after a refund, expired points.
- Sample customers are recorded by a one-shot job, not by the service and not by SQL: the
  same image under profile `seed`, calling the purchase, redemption and refund operations
  with its own clock set back. It needs both the profile and `loyalty.demo.sample-data=true`
  to record anything, and it runs with the service's database role, so it can do nothing the
  service cannot.
- If a deployment's settings make one sample customer's story impossible, that customer is
  skipped with a warning and the stack still starts.
- Which package may use which is a build rule, not a convention. The one cycle that existed
  (configuration depending on a service) was removed first.
- A purchase's time is `recordedAt` in the answer to recording it and in its history; a
  grant's is `earnedAt`; an activity entry's is `createdAt`, as on the journal entry it describes.

## 4. Acceptance criteria

| ID | Given / When / Then |
|---|---|
| AC-01 | GIVEN a purchase of 50.99 USD WHEN it is recorded THEN 50 points are earned and the exact amount, currency and rule are kept |
| AC-02 | GIVEN purchases of 0.99 and 1.00 WHEN recorded THEN they earn 0 and 1 points |
| AC-03 | GIVEN a recorded purchase WHEN the identical request is retried (also concurrently) THEN the original result is returned and no more points are earned |
| AC-04 | GIVEN a recorded purchase WHEN its id is reused with a different amount or customer THEN `409 PURCHASE_CONFLICT` and nothing changes |
| AC-05 | GIVEN a USD deployment WHEN a purchase arrives in another currency THEN `422 CURRENCY_NOT_SUPPORTED` |
| AC-06 | GIVEN invalid input WHEN submitted THEN `400` with a stable code and the offending field |
| AC-07 | GIVEN purchases WHEN the balance is read THEN it is the sum of unexpired, unspent points; unknown customer is `404 CUSTOMER_NOT_FOUND` |
| AC-08 | WHEN the catalog is listed THEN active rewards are returned with their cost; discontinued ones are not |
| AC-09 | GIVEN enough points WHEN a reward is redeemed THEN `201` and the balance drops by its cost |
| AC-10 | GIVEN too few points WHEN a reward is requested THEN `409 INSUFFICIENT_POINTS` with available and required; balance unchanged |
| AC-11 | WHEN the reward is unknown / discontinued / the customer unknown THEN `404 REWARD_NOT_FOUND` / `409 REWARD_UNAVAILABLE` / `404 CUSTOMER_NOT_FOUND` |
| AC-12 | GIVEN a redemption WHEN retried with the same key THEN points are spent once; a different reward under that key is `409 IDEMPOTENCY_KEY_CONFLICT`; no key is `400 IDEMPOTENCY_KEY_REQUIRED` |
| AC-13 | GIVEN points for exactly three redemptions WHEN sixteen arrive at once THEN exactly three succeed and nothing is overspent |
| AC-14 | GIVEN points earned on 15 March WHEN 12 months pass THEN they are usable through the end of 15 March UTC and not from 16 March 00:00; no background job is involved |
| AC-15 | GIVEN points earned at different times WHEN a reward is redeemed THEN those closest to expiry are consumed first |
| AC-16 | Each expiry offering, the month-end rule and the zone behave as defined, including leap day and daylight-saving edges |
| AC-17 | PROSPECTIVE keeps stored expiry after a policy change; RETROACTIVE recomputes under the current policy |
| AC-18 | GIVEN invalid or missing configuration WHEN the service starts THEN it refuses to start and names the setting |
| AC-19 | WHEN any request fails THEN the body is an RFC 9457 problem document with a stable `code` and the request's correlation id |
| AC-20 | GIVEN a failure in the middle of a purchase or redemption THEN nothing partial is stored |
| AC-21 | WHEN the service and database are up THEN the health endpoint reports UP |
| AC-22 | GIVEN the database is busy or cannot be reached WHEN a request arrives THEN `503 SERVICE_UNAVAILABLE` with `Retry-After`, nothing is stored, the same request succeeds when retried, and service resumes without a restart |
| AC-23 | WHEN a request fails THEN exactly one log event records its code, status, route, cause, correlation id and the customer's keyed reference, with a stack trace only for a server fault; the customer id itself is never logged |
| AC-24 | GIVEN a purchase whose points are unspent WHEN it is refunded in full THEN its points are taken back from that purchase, nothing is owed, and the balance reports no debt |
| AC-25 | GIVEN a purchase WHEN it is refunded in parts THEN each part reverses only what the remaining amount no longer earns; a refund beyond what is left is `409 REFUND_EXCEEDS_PURCHASE` with the refundable amount, also when refunds race |
| AC-26 | GIVEN a purchase whose points were spent WHEN it is refunded THEN the customer's other points are taken closest to expiry first, the rest becomes debt shown separately from a negative net balance, nothing can be redeemed, and later earnings pay the debt before they can be spent |
| AC-27 | GIVEN a purchase whose points expired unused WHEN it is refunded THEN nothing is owed and other points are untouched; points spent before the rest expired are still owed |
| AC-28 | GIVEN a refund WHEN it is retried (also concurrently) THEN nothing more is reversed; its id reused for a different refund is `409 REFUND_CONFLICT`; an unknown or another customer's purchase is `404 PURCHASE_NOT_FOUND` |
| AC-29 | GIVEN the example program and points earned in the last 12 months WHEN the tier is read THEN the customer has no tier below 500, Silver from 500, Gold from 2,000, Platinum from 5,000, with the points missing for the next tier; spending does not lower it and a refund does |
| AC-30 | GIVEN a purchase that earned a tier WHEN 12 calendar months have passed since it THEN it no longer counts; no background job is involved |
| AC-31 | WHEN the walkthrough is run from the browser's developer console on the Swagger UI page THEN each call has the effect of the API call it is, and a refusal is shown as a problem document with its status and correlation id |
| AC-32 | GIVEN a customer who has earned, spent, been refunded and repaid a debt WHEN their purchases, grants of points, redemptions, refunds, debt and activity are read THEN each shows what was recorded, newest first; every grant's points are accounted for (left, redeemed, refunded, paid to debt); the debt entries add up to the debt and the activity to the net balance; an expired grant is shown as EXPIRED and is not in the balance; an unknown customer is `404 CUSTOMER_NOT_FOUND`; nothing is changed by reading |
| AC-33 | GIVEN a purchase, a redemption and a refund WHEN the activity is read THEN each change to the customer's points is there, newest first, with the purchase, reward or refund that caused it and a sentence describing it |
| AC-34 | GIVEN more records than fit on a page WHEN the pages are followed THEN every record is listed exactly once, newest first, unmoved by what is recorded meanwhile; a page size outside 1 to 200 or an invalid cursor is `400 VALIDATION_FAILED` naming the field |
| AC-35 | GIVEN a deployment that has not switched the customer list on WHEN it is requested THEN `404 NOT_FOUND`, as for a route that does not exist; GIVEN one that has THEN every customer id is listed once, in order, and the service warns at startup that the list is on |
| AC-36 | GIVEN the sample-data job WHEN it runs without its setting THEN nothing is recorded; WHEN it runs with it THEN five sample customers exist whose stored points add up, among them one who owes points after a refund and one whose points expired over a year ago; WHEN it runs again THEN nothing changes |
| AC-37 | GIVEN a program file WHEN the service starts THEN it runs that program and describes it on request: its name, currency, earn rate, expiry and tiers. Tiers are the program's own, any number by any names, including a tier every customer holds; a customer below the lowest has no tier; a program without tiers, which is what the service is with no program file, gives nobody one. Levels that are unnamed, named twice or not increasing stop startup |
| AC-38 | GIVEN a program's rewards WHEN the migration job runs THEN the catalog holds exactly those as redeemable: new ones added, changed ones updated, dropped ones made inactive and kept for the redemptions that name them. The service's own role cannot write the catalog |
| AC-39 | GIVEN a planned feature that is not built WHEN its flag is switched on THEN the service refuses to start: authentication with no access policy supplied, rate limiting, the program administration API. Every such flag is off as shipped |
| AC-40 | GIVEN a refund that turns available points into debt WHEN the balance is read at the same moment THEN it shows the balance before the refund or the balance after it, never points both available and owed |

Security criteria SEC-01 to SEC-11 are listed in [security.md](security.md). The log fields,
error catalog and alert conditions are in [observability.md](observability.md).

## 5. Verification: criterion to test

Lanes: **U** unit (`*Test`, no containers), **I** integration (`*IT`, real PostgreSQL),
**A** acceptance (`acceptance/*AT`, black-box HTTP), **S** security (`security/*IT`).

| ID | Tests |
|---|---|
| AC-01 | U `EarningRulesTest.floorsPerPurchase`, `keepsExactAmountAndNamesTheRule`; I `LedgerPersistenceIT.purchaseIsStoredForAudit`; A `ac01_` |
| AC-02 | U `EarningRulesTest.floorsPerPurchase`, `roundingIsNotPooledAcrossPurchases`; I `subDollarPurchaseEarnsNothing`; A `ac02_` |
| AC-03 | I `concurrentDuplicatePurchasesEarnOnce`; A `ac03_` |
| AC-04 | A `ac04_` |
| AC-05 | U `EarningRulesTest.refusesOtherCurrencies`; A `ac05_` |
| AC-06 | U `EarningRulesTest.refusesInvalidAmounts`, `InputRulesTest` identifier tests; A `ac06_` |
| AC-07 | U `PointsLedgerRulesTest.availableExcludesExpiredAndSpent`; A `ac07_` |
| AC-08 | A `ac08_` |
| AC-09 | U `PointsLedgerRulesTest.exactBalanceCanBeSpent`; A `ac09_` |
| AC-10 | U `PointsLedgerRulesTest.refusesOverspend`; A `ac10_` |
| AC-11 | A `ac11_` |
| AC-12 | U `InputRulesTest.missingIdempotencyKey`; I `concurrentRetriesOfOneRedemptionSpendOnce`; A `ac12_` |
| AC-13 | I `concurrentRedemptionsNeverOverspend` (fails when the customer lock is removed: checked) |
| AC-14 | U `ExpiryCalculatorTest.endOfDayOffering`, `PointsLedgerRulesTest.expiryBoundaryIsExclusive`; I `expiryNeedsNoBackgroundJob`; A `ac14_` |
| AC-15 | U `PointsLedgerRulesTest.earliestExpiryFirst`, `tieBreakIsDeterministic`, `allocationInvariants`; A `ac15_` |
| AC-16 | U `ExpiryCalculatorTest` (all); I `ConfigurableExpiryIT.daysOfferingAsDefault`, `instantOfferingWithRollForwardAndZone` |
| AC-17 | U `PointsLedgerRulesTest.policyChangeModes`, `retroactiveCanShorten`; I `ConfigurableExpiryIT.prospectiveKeepsStoredExpiry`, `retroactiveRecomputesExpiry` |
| AC-18 | U `ConfigurationTest.invalidConfigurationIsRefused`, `EarningRulesTest.refusesInvalidConfiguration`, `CustomerRefTest.weakCustomerRefKeyIsRefused`; I `StartupRefusalIT.invalidConfigurationPreventsStartup`, `missingOrWrongSecretPreventsStartup` |
| AC-19 | U `FailureContractTest.statusOnlyFailuresHaveACode`, `containerProblemDocumentIsWellFormed`; A `ac19_`; S `errorsRevealNoInternals`, `failuresOutsideTheApplicationAreAnsweredAndLogged`, `requestsNoClientWouldSendAreRefused` |
| AC-20 | I `failedPurchaseRollsBackCompletely`, `failedRedemptionRollsBackCompletely` |
| AC-21 | A `ac21_`; Compose health checks; `scripts/smoke.ps1` |
| AC-22 | I `DatabaseFailureIT.busyDatabaseIsARetryableRefusal`, `unreachableDatabaseIsReportedAndRecoveredFrom` |
| AC-23 | U `CustomerRefTest.customerRefIsTheDocumentedKeyedHash`; I `DatabaseFailureIT` (both); S `logsAreStructuredAndClean`, `accessPolicySeamGuardsEveryRoute`, `failuresOutsideTheApplicationAreAnsweredAndLogged`, `failureAfterTheResponseHasStarted`, `requestsNoClientWouldSendAreRefused`, `databaseErrorDetailStaysOutOfLogsAndResponses` |
| AC-24 | U `RefundRulesTest.ownPointsFirst`, `reversalInvariants`; A `ac24_` |
| AC-25 | U `RefundRulesTest.refundReversesWhatTheRemainingAmountNoLongerEarns`, `refundIsBounded`; I `RefundPersistenceIT.concurrentRefundsNeverExceedThePurchase`; A `ac25_` |
| AC-26 | U `RefundRulesTest.spentPointsComeFromOtherPointsThenDebt`; I `RefundPersistenceIT.refundsDebtAndRepaymentStayConsistent`; A `ac26_` |
| AC-27 | U `RefundRulesTest.expiredUnusedPointsAreNotOwed`; A `ac27_` |
| AC-28 | I `RefundPersistenceIT.concurrentDuplicateRefundsApplyOnce`; A `ac28_` |
| AC-29 | U `TierRulesTest.tierBoundaries`, `tierLevelsMustBeNamedAndIncrease`; A `ac29_` |
| AC-30 | U `TierRulesTest.tierWindowStart`; A `ac30_` |
| AC-31 | By hand: run in the page by browser automation ([verification.md](verification.md)). No automated test of its own; the acceptance tests make the same calls over HTTP |
| AC-32 | I `HistoryViewsIT.expiredGrantsAreShownAndNotCounted`, `grantsShowTheExpiryInForce`; A `ac32_` (two tests) |
| AC-33 | A `ac33_` |
| AC-34 | U `InputRulesTest.pagingDefaultsAndBounds`, `refusesInvalidPaging`; A `ac34_` |
| AC-35 | I `HistoryViewsIT.customerListIsOffUnlessSwitchedOn`; S `accessPolicySeamGuardsEveryRoute` |
| AC-36 | I `SampleDataIT.sampleCustomersAreRecordedOnceAndObeyTheRules`, `sampleCustomersIncludeDebtAndExpiry` |
| AC-37 | U `TierRulesTest.tiersAreTheProgramsOwn`, `tierLevelsMustBeNamedAndIncrease`, `ConfigurationTest.aProgramNeedsNeitherTiersNorRewards`; I `ProgramIT.theProgramDescribesItself`, `anotherCompanysProgram`, `aProgramWithoutTiers` |
| AC-38 | I `ProgramIT.theCatalogFollowsTheProgram`; S `DatabasePrivilegesIT.applicationRoleIsLeastPrivilege` |
| AC-39 | I `StartupRefusalIT.unbuiltFeaturesCannotBeSwitchedOn` |
| AC-40 | I `RefundPersistenceIT.aBalanceReadDuringARefundSeesOneMoment` |

Acceptance tests that move the clock (AC-14, AC-15, AC-27, AC-30) are skipped when the suite is
pointed at an already-deployed stack, because a deployed service's clock cannot be controlled
from outside.

Not a numbered criterion: `OpenApiContractIT` checks that `docs/openapi.yaml`, which the
Swagger UI page offers, lists exactly the routes and error codes the service has, and that
real answers and the description's own examples have the fields it documents, the history
views and the customer list included. `ApiBoundaryTest` (unit lane) checks that every
operation takes and returns the API model only, and that the model and the description name
the same fields, request bodies included.

## 6. Security and data

See [security.md](security.md). Summary: no authentication in this delivery (local use only);
secrets only as mounted files; two database roles; customer identifiers kept out of logs,
where a keyed reference stands in for them; synthetic data only.

## 7. Delivery and handoff

- A Git repository of its own, published at `https://github.com/dld3985/loyalty-points` on
  2026-12-18 at the builder's instruction. Until then it was kept local, with no remote.
  No tags, and no licence chosen.
- Local deployment by Docker Compose, loopback only, started by one command
  (`scripts/start`). Run on Windows. No other host is tested, by decision: the service runs in a
  container ([verification.md](verification.md)).
- To see everything: the Swagger UI page at `http://127.0.0.1:18081`, which the start
  command opens, by pressing *Execute* or from the browser's developer console. Both are
  described in [demo.md](demo.md).
  Both show what is recorded as well as take new operations.
- The design, the full data model included, is in the [README](../README.md#design).
- What was measured, and what was not, is in [verification.md](verification.md).
