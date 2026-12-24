# Architecture & Trade-offs

This is a small system only because the brief makes it small. The parts worth defending are the boundaries: what is an event, what is a ledger entry, what is derived, and which clock decides each number. I have tried to keep one rule per boundary so the live defence can be a walk through numbers rather than a defence of incidental cleverness.

The code in this repository is the Java 8-compatible implementation described below. The build uses only the JDK and has no generated or vendored code.

## 1. Shape of the system

No web layer, no persistence, no UI, no database. The whole thing is a single Java package, `ledger`, compiled with `javac` against the JDK only. There are no annotations, dependency-injection containers, ORMs or test frameworks. `scripts/compile-main.sh` builds `src/main/java` into `build/classes/main`; `run.sh`, `test.sh` and `failing-test.sh` are thin wrappers around that.

The flow is:

```
fixed event stream E1..E10 (EventStream, immutable events)
        |
        v
  LedgerEngine.replay()
        |
        +--> ledger entries (append-only, immutable LedgerEntry rows)
        +--> authorizations + AuthTransition journal
        +--> FeeAssessment records
        +--> DailyAccrual memos (not ledger entries until Day 6)
        +--> ErrorRecord records
        +--> DayReport snapshots for printing and tests
        |
        v
  Replay.render(engine) -> day-by-day text
```

`EventStream` is the only place the ten events are written down. `Currency` and `Money` own precision and formatting. `Event`, `LedgerEntry`, `Authorization` and the small record classes hold data. `LedgerEngine` contains all rules. `Replay` only formats; it makes no decisions. That split matters for the failing-test discussion: the design tension lives in the engine's accrual rule, not hidden in the printer.

Java 8 is the language baseline: no `var`, no records, no `List.of`. That is deliberate because the assessment machine has `javac 1.8.0_312`. Data holders use `public final` fields and immutable classes; the lists handed to callers are unmodifiable copies. The engine's internal lists are private and only grow.

## 2. Money and precision

Amounts are signed `long` integers in each currency's minor unit:

- AED: 2 decimal places, 100 fils per dirham. AED 1,200.00 is `120000L`.
- BHD: 3 decimal places, 1000 mils per dinar. BHD 10.000 is `10000L`.

`Money.parse()` reads decimal strings, strips commas, and rejects too many decimal places (`AED 0.001` and `BHD 0.0001` throw `IllegalArgumentException`). It never touches `double` or `float`. Addition, subtraction, comparison and formatting are exact integer operations; `plus`, `minus` and `compareTo` all reject a mismatched currency. Formatting is manual through `String.format(Locale.ROOT, "%,d.%0Nd", ...)`, including negatives and thousands separators.

I could have used `BigDecimal` throughout. It would also be correct if every operation set its context and rounding explicitly, but `long` minor units make rounding an explicit integer division and make "this amount cannot exist in this currency" a parse-time error. The `long` range is far beyond the balances here (roughly 92 quadrillion fils). For a real multi-currency core I would want a currency-aware amount type and likely `BigDecimal` for rates and FX; this brief has two currencies and one fixed daily rate, so the smaller representation wins.

## 3. Append-only ledger and derived balances

`LedgerEngine` owns a private `List<LedgerEntry> entries`. Each entry is immutable and carries:

- a monotonically increasing entry ID (`LE-0001`, ...) and sequence number
- a source (`E1`, `E5`, `E10`, `FEE:ACC-001:DAY5`, `INTEREST:ACC-001`)
- a kind (`CREDIT`, `DEBIT`, `INSTALMENT`, `SETTLEMENT_DEBIT`, `REVERSAL`, `FEE`, `INTEREST_CAPITALISATION`)
- account, posting day, value date, signed amount, memo

The list is only appended to, through one private `appendEntry()`. Callers receive `entries()` as an unmodifiable copy of the list; there is no update or delete method. Fees, settlements, reversals, the three E10 instalments and the final interest credits are all ordinary appended entries, not side tables the balance has to remember to consult. E7 stays as a debit of AED -620.00 forever; E9 is a separate +620.00 entry.

Balances are **derived**, never stored as the source of truth:

```
balance(account, value_date = D, posted_through = T) =
    sum(entry.amount.minor() for entry in entries
        if entry.accountId == account
        and entry.valueDate <= D
        and entry.postedDay <= T)
```

`currentLedgerBalance()` sums every booked entry. `availableBalance()` is ledger minus active approved holds. These are O(entries) scans per query; at ten events that is nothing. A production ledger would keep indexed views or checkpoints, but those would be caches of this definition, not new rules. Reversal audit is trivial: the original and the opposite entry are both present.

The alternative I dropped was a mutable `balance` field on `Account` plus a separate entry history. It is faster to read and easier to get wrong: every posting path must remember to update the cache, reversals tempt in-place edits, and restatement queries need a second derived model anyway. Since the brief makes append-only explicit, making the log the only source of truth is the honest structure.

## 4. Replay loop and the two clocks

Replay is one pass over Days 1-6. Events are grouped by **posting day** and sorted by original `streamIndex` within a day. For each day:

1. apply that day's events in stream order;
2. for each account, assess that day's overdraft fee on the closing ledger balance;
3. for each account, record that day's interest accrual on the post-fee closing balance (a memo, not yet a ledger entry);
4. snapshot the day report.

After Day 6's snapshot, capitalise the sum of each account's daily accruals as one credit per account, then fill in the Day 6 final balances. `replay()` may run only once per engine; a second call throws `IllegalStateException`, so entries cannot be double-booked by accident.

Every event has two dates, and most of the interesting behaviour comes from not conflating them:

- **Posting day** decides *when* an event hits the engine and *whether it is known* at a day close. E7 is posted Day 5; E9 is posted Day 6.
- **Value date** decides *which closing balance* an entry contributes to in a value-date query. E7 and E9 both carry value date Day 2.

Worked contrast for Day 2, ACC-001:

- At the close of Day 2, only E1 and E2 exist: +1,200.00 - 950.00 = +250.00. E3 is a hold, not an entry. No fee. Interest memo 250.00 x 0.0004 = 0.10.
- At the end of Day 5, after E7 is posted, a value-date query `valueDate <= 2, postedThrough = 5` gives 1,200.00 - 950.00 - 620.00 = **-370.00**. This is the criterion 1 number. It is a *restated view*, not the close of Day 2.
- At the end of Day 6, after E9 is posted, the same restated view is back to +250.00 because E9's +620.00 also has value date Day 2.

The fee rule, by contrast, is tied to the **posting-day close**, not to the restated value-date view. At Day 5's close the ledger has E1, E2, E4, E5 and E7: 1,200 - 950 + 400 - 185 - 620 = -155.00. The fee is assessed for Day 5. If fees were recomputed by value date after all events, Days 2, 4 and 5 would all look negative at the end of Day 5, producing up to three fees; if the Day 2 fee were then folded into the Day 2 value-date balance, the balance would change again. Close-of-day gives one consistent, reproducible trigger and makes the criterion 2 refusal clean. The trade-off is that a later backdated entry does not cause a fee for the earlier value date even though a restated balance for that date is negative.

## 5. Overdraft fee

`OVERDRAFT_FEE_MAJOR = 25`, converted to minor units by the account's currency (`25 * minorPerUnit`, i.e. 2500 fils for AED). At most one fee per account per day, checked explicitly with a `feeKeys` set keyed `accountId + ":" + day`.

At each day's close, after events, for each account:

- compute the value-date closing balance for that day using entries posted so far (`valueDate <= day`);
- if it is strictly negative and no fee has yet been assessed for `(account, day)`, append a `FEE` entry of -25.00 with `postedDay = day` and `valueDate = day`, and record a `FeeAssessment` with the trigger balance and post-fee balance.

Actual assessments: only one, on Day 5 for ACC-001. Trigger -155.00, after fee -180.00, value date Day 5. Day 6 closes at +440.00 before interest and no new fee. ACC-002 closes positive or zero every day.

Design points:

- The fee is not a rejection of the debit; the debit posts and the balance may go negative. The overdraft-fee rule exists for that case.
- A fee cannot trigger a second fee on the same day: the `(account, day)` key is set once. It could be assessed again on the next day's close if the account is still negative. That does not happen in this stream because E9 restores the principal on Day 6.
- Fees are booked before the day's interest accrual. On Day 5 the accrual is zero either way because both -155.00 and -180.00 are non-positive; on Day 6 the -25.00 fee is already inside the 440.00 base.
- A synthetic test confirms the per-day behaviour: if an account stays negative with no further events, it is charged once at each close, and never twice at one close.

The fee schedule is stated as "AED 25.00". I apply the same nominal 25 units in the account's own currency; ACC-002 never goes negative, so no BHD fee exists in this replay. Inventing an FX conversion for a BHD overdraft would be a rule not in the brief.

## 6. Interest accrual and capitalisation

Rate: 0.04% per day = 4/10000 = 1/2500, applied as simple interest to the positive closing ledger balance of each day. No daily compounding: accruals are memos and become one ledger credit per account once, at the end of Day 6. A balance of zero or below earns zero (and is never charged negative interest).

Daily amount in minor units: `roundHalfAway(balanceMinor * 4, 10000)` when `balanceMinor > 0`, else 0.

Actual path for ACC-001:

| Day | Closing base after fee | Exact interest | Rounded daily memo |
|---:|---:|---:|---:|
| 1 | 250.00 | 0.100 | 0.10 |
| 2 | 250.00 | 0.100 | 0.10 |
| 3 | 650.00 | 0.260 | 0.26 |
| 4 | 465.00 | 0.186 | 0.19 |
| 5 | -180.00 | not positive | 0.00 |
| 6 | 440.00 | 0.176 | 0.18 |

Capitalised total = 0.10 + 0.10 + 0.26 + 0.19 + 0.00 + 0.18 = **AED 0.83**, booked as one credit on Day 6 with value date Day 6. Final balance 440.00 + 0.83 = 440.83. The unrounded total would have been 0.822, which rounds once to 0.82; that 0.01 difference is exactly why criterion 8 is refused.

ACC-002:

| Day | Base | Exact | Rounded |
|---:|---:|---:|---:|
| 1-4 | 0.000 | 0 | 0.000 |
| 5 | 10.000 | 0.004 | 0.004 |
| 6 | 10.000 | 0.004 | 0.004 |

Total **BHD 0.008**, one credit; final BHD 10.008.

Why round daily at all? Because the rule says "the rounded daily accruals must sum exactly to the capitalised total". The daily accrual is the accounting object; its rounded minor-unit value is recorded; the capitalised credit is their arithmetic sum. No second rounding step exists to disagree with the first.

### The known design tension: no restatement of closed days

Accruals are path-dependent in posting time. At Day 5's close, E9 is not yet known: closing balance -180.00, accrual 0.00. E9 arrives on Day 6 with value date Day 2. Looking back at the end of Day 6, every entry with value date <= Day 5 sums to 440.00 (the fee stays), which at 0.04% gives 0.176 -> 0.18. A pure value-date restatement would give Day 5 an accrual of 0.18 and ACC-001 a capitalised total of 1.01 instead of 0.83. If restatement also reconsidered the fee, another number appears.

I chose not to restate closed-day accruals. Reasons:

- A day's accrual is reported at its close; reopening it means restating a number already communicated, with no rule for clawing back or topping up accruals.
- Reopening Day 5's accrual invites reopening Day 5's fee (the restated close is positive), which changes the interest base again. That is a policy loop, not a bug fix.
- The append-only log still lets anyone compute the restated view; the engine just refuses to rewrite history implicitly.

`src/test/java/ledger/FailingDesignTension.java` encodes the alternative: it asserts Day 5 accrual = AED 0.18 and fails with the engine's actual AED 0.00. I kept it as the one failing test because a design that hides this cost behind a green suite is not being honest about which clock it chose. A production version would need a product decision: either restate through explicit adjustment entries (append a reversal of the Day 5 accrual memo and a new one) or freeze daily accruals and disclose that they are path-dependent. I chose freeze for this exercise.

## 7. Authorizations and settlements

An authorization is not a ledger entry. `Authorization` holds `authId`, account, hold amount, authorization day, status (`APPROVED`, `DECLINED`, `SETTLED`) and the available balance after the decision. Each decision or transition is appended to an `authTransitions` list, so the per-day output shows states as of that day rather than letting the final state leak backwards. `DayReport` copies `authorizationStates` at each close.

Approval test at the time the event is processed:

```
ledger = currentLedgerBalance(account)          // all entries posted so far
holds  = activeHoldsTotal(account)              // approved, unsettled holds
availableAfter = ledger - holds - newHold
approve if availableAfter >= 0 else decline
```

- **E3, Day 2, Auth-A hold 200.00:** ledger 250.00, holds 0.00, available after 50.00 -> APPROVED. Ledger is unchanged; available drops to 50.00. Day 3 closes at 650.00 ledger, 200.00 hold, 450.00 available.
- **E5, Day 4, Auth-A settles for 185.00:** Auth-A is active; 185.00 <= 200.00 hold. Append a settlement debit of -185.00 (value date Day 4 from E5), status becomes SETTLED, the full 200.00 hold is released. Ledger 650.00 - 185.00 = 465.00, available 465.00. The unused 15.00 is no longer reserved.
- **E6, Day 4, Auth-Z settles for 180.00:** no authorization record. Append an `UNKNOWN_AUTHORIZATION` error, no ledger entry. Day 4 stays 465.00 instead of 285.00.
- **E8, Day 5, Auth-B hold 90.00:** ledger already -155.00 after E7 (posted earlier the same day). No active holds. Available after = -155.00 - 0 - 90.00 = -245.00 < 0 -> DECLINED. No hold is applied. A declined record is stored for reporting; it is not looked up as a valid settlement.

Settlement policy beyond the stream: if the authorization is unknown, declined or already settled, reject with `UNKNOWN_AUTHORIZATION` or `AUTH_NOT_ACTIVE`; if the settlement exceeds the hold, reject with `SETTLEMENT_EXCEEDS_HOLD`; if the authorization belongs to another account, reject. These are recorded as errors with no ledger effect. A real card system might allow settlement above the authorization by drawing on available balance, but that is a product rule not present here, and allowing it silently would make the authorization limit meaningless.

There is no hold-expiry rule. An approved hold stays active until settled or released. Auth-B never becomes active, so there is nothing to expire.

## 8. E10 and instalment splitting

E10 is a credit of BHD 10.000 posted Day 5 with value date Day 5, delivered as three instalments. `splitInstalments(totalMinor, count)` uses integer division and remainder (`/` and `%`): 10000 = 3 x 3333 + 1, so the parts are [3334, 3333, 3333]. Earlier parts get the remainder. The three ledger entries each have source E10, their own entry ID, an instalment memo, and the same posting/value date; their sum is exactly 10000 mils.

Alternatives rejected: 3.334 each sums to 10002 (over-credits by 0.002); 3.333 each sums to 9999 (short by 0.001); a fourth 0.001 residual entry contradicts "three instalments"; tracking sub-mil fractions contradicts BHD precision. Because all three share one date, the "first gets the extra mil" convention has no effect on balances or interest here. If instalments were scheduled on different dates, the convention would matter and should be specified by the product.

## 9. Errors and reporting

Business failures are data, not exceptions: `ErrorRecord(day, eventId, code, message)` is appended and replay continues. The stream has one error, `UNKNOWN_AUTHORIZATION` on E6. Declined Auth-B is an authorization state, not an error. Programming errors (unknown account in an event, currency mismatch, duplicate event ID, replay called twice) throw `IllegalArgumentException` or `IllegalStateException`; they should fail loudly because the fixed stream should never contain them.

`DayReport` carries, per day: closing ledger balances after fees and before capitalisation; available balances; active holds; that day's fees, accruals, authorization transitions and errors; the authorization state map as of that day; and on Day 6 the capitalised amounts and final balances. `Replay.render()` formats those snapshots; it does not query live authorization status when printing an earlier day.

## 10. Tests without a test framework

The passing suite is `LedgerTestSuite`, run by `./test.sh`. It uses `TestKit`, a 100-line helper in the test tree that registers named checks, catches an `AssertionError`, prints a line and exits non-zero if anything failed. This keeps the environment dependency-free: no JUnit jar, no Maven local repository, no Gradle daemon. The cost is that test output is plainer than a framework's and there is no IDE integration out of the box. For 62 tests this is a fair trade.

The suite covers:

- money storage, precision rejection, exact arithmetic, currency mismatches, immutability;
- rounding and instalment helpers, including property-style loops over totals and counts;
- the fixed event stream and its dates;
- every day's closing, available and active-hold numbers;
- authorization transitions and per-day state snapshots;
- settlement, unknown authorization, declined authorization, fee timing and once-per-day behaviour;
- every daily accrual, capitalisation entry and the sum invariant;
- E10's three instalments and their total;
- reversal details and a synthetic reversal of a multi-entry event;
- append-only log structure, source counts and unmodifiable views;
- one test per acceptance criterion, labelled accepted or refused;
- rendered output, including that Day 1 does not leak the final authorization state.

`FailingDesignTension` is deliberately outside the suite and outside `TestKit`. Running it is expected to produce an assertion failure and a non-zero exit code.

## 11. Trade-offs, stated plainly

| Decision | Chose | Gave up | Why |
|---|---|---|---|
| Language baseline | Java 8, JDK only, `javac` scripts | newer language features; Maven/Gradle conveniences | Runs on the installed JDK with zero downloads; verbose data classes are acceptable at this size. |
| Money representation | `long` minor units in `Money` | `BigDecimal` convenience, arbitrary currencies | No floating-point risk; precision enforced per currency at parse. |
| Source of truth | append-only entry list, derived balances | O(1) cached balance reads | Audit, reversals as entries, restatement queries, no mutation bugs. |
| Immutability | `final` fields and classes; unmodifiable copies for callers | JavaBean-style setters / frameworks that expect them | No accidental edits to events, entries or snapshots. |
| Fee timing | close of posting day, closed days stay closed | retroactive value-date fees | Avoids multiple fees and a circular fee base; criterion 2 follows. |
| Interest timing | path-dependent daily memos, no restatement | pure value-date interest view (1.01 total) | No reopening/reporting loop; cost is the failing test and 0.18 difference on Day 5. |
| Rounding | per-day half away from zero; capitalised total = sum of rounded daily | single rounding of the unrounded total (0.82) | Sum condition holds; 0.01 stays with the customer. |
| E10 split | largest-remainder style split, earlier gets the extra mil | visual equality of three entries | Preserves BHD 10.000 total; all share a date so order is immaterial here. |
| E10/E9 order | bucket by stated posting day | strict list-position clock | Day 5 close sees a Day 5 event; ACC-002 earns both daily accruals. |
| Holds | separate authorization state, not ledger entries | one unified journal for auth + ledger | Matches "holds affect available, not ledger"; adds a small parallel state model. |
| Settlement | release full hold, book actual 185.00 | leaving 15.00 held or requiring exact match | Matches partial-capture intuition and criterion 3. |
| Reversal | append opposite net entry; fee untouched | full counterfactual rollback | Append-only and explicit; criterion 6 refused. |
| Errors | collect and continue | fail-fast on first error | Replay prints all issues and daily state; E6 does not hide later events. |
| Tests | in-repo `TestKit` runner | JUnit assertions and tooling | No dependency resolution; readable, self-contained suite. |

## 12. Limits and what I would do next

This is an exercise core, not a bank ledger. It has no persistence, no concurrency control, no idempotency keys, no multi-currency posting, no FX, no customer identity, no time zones, no back-office adjustment workflow, no hold expiry, no interest restatement policy, and no performance work beyond linear scans. The ten-event stream is fixed in `EventStream`; the engine itself accepts any `List<Event>` and validates IDs, so additional events can be replayed, but some rules for unexercised cases (settlement above hold, reversal of a settlement, duplicate authorizations, same-day authorization after a fee) are my declared defaults rather than requirements from the brief. Those defaults are in `AMBIGUITIES.md` so they can be challenged.

If I had more time, the first three things I would do are: (1) write down a restatement policy for accruals and fees and add explicit adjustment entries rather than leaving the path-dependence as only a failing test; (2) add property-based tests for sum preservation, append-only sequencing and rounded accrual totals; (3) replace linear scans with indexed views once the log stops being a six-day teaching example. None of those belongs in the current ticket; the code is deliberately small enough to defend line by line.

## 13. Questions I expect in the live defence

**Why is the fee on Day 5 when E7's value date is Day 2?** E7 was not posted until Day 5. At the Day 2 close the ledger was +250.00. Fees are assessed on what is booked at each close; value date alone does not reopen a closed day.

**Then what is AED -370.00?** A restated Day 2 view computed after E7 arrived on Day 5: entries booked through Day 5 with value date <= Day 2, before fees. It is not the number that was reported at the Day 2 close, and that qualifier is part of accepting criterion 1.

**Why does the fee survive E9?** E9 reverses E7's own principal entry, +620.00. The fee is a separate entry created at the Day 5 close. No rule or event refunds it. Final balance is 440.83, not 465.00.

**Why is BHD 10.000 split 3.334 + 3.333 + 3.333?** Three equal 3.334 instalments would credit 10.002. The split preserves both the count of three and the total 10.000; the first instalment takes the one-mil remainder.

**Why is capitalised interest 0.83 and not 0.82?** The daily rounded accruals are 0.10, 0.10, 0.26, 0.19, 0.00 and 0.18. Their sum is 0.83 and the capitalised credit is exactly that sum. Rounding the unrounded total (0.822) once would give 0.82 and break the required sum invariant.

**Why does the failing test stay?** Because the engine does not restate Day 5 after E9. The test asserts the restated answer (0.18) and fails against the chosen path-dependent answer (0.00). Keeping it visible is more honest than hiding the limitation; a production decision would need an explicit restatement policy.
