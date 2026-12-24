# In-Memory Account Ledger Core (Java)

Repository: <https://github.com/bablukumar5xx/account-ledger-core-java> (public; readable without signing in).

A six-day, append-only account ledger core for ACC-001 (AED, 2 decimal places) and ACC-002 (BHD, 3 decimal places). It replays the ten-event stream E1-E10, applies the authorization, settlement, reversal, overdraft-fee and daily-interest rules, and prints a day-by-day report.

No web layer, no persistence, no UI, no database, no third-party libraries. It is plain Java 8-compatible code in one package, `ledger`, built with `javac` and run with `java`. No Maven or Gradle download is needed.

The standalone **Architecture & Trade-offs Document** is [`docs/architecture-and-trade-offs.pdf`](docs/architecture-and-trade-offs.pdf) (4 pages, A4). It covers what breaks at scale, value-dated entries in a UAE-licensed bank with a pre-go-live control, the authorization lifecycle, and the simplifications this build deliberately defers. It does not restate the event stream or the rule text in this README. The editable HTML source is [`docs/architecture-and-trade-offs.html`](docs/architecture-and-trade-offs.html).

## Run it

From the repository root, with JDK 8 or newer on `PATH`:

```sh
./run.sh
```

That compiles `src/main/java` into `build/classes/main` and runs `ledger.Replay`. It prints the event stream, each day's closing ledger balance, available balance and active holds, fee assessments, interest accruals, authorization states, errors, the value-date restatement for ACC-001, the end-of-window ledger entries and a summary.

Run the passing core suite:

```sh
./test.sh
```

Expected: **Ran 62 tests: 62 passed, 0 failed**.

Run the deliberately failing test:

```sh
./failing-test.sh
```

Expected: exit code 1 and

```
java.lang.AssertionError: restating Day 5 after E9 should accrue AED 0.18, but the engine reports AED 0.00 (Day 5 closed negative before E9 was posted)
```

That failure is the point. The test is the separate class `ledger.FailingDesignTension`, not part of `ledger.LedgerTestSuite`, so the normal suite stays green. This README, the comment in `FailingDesignTension.java` and `ARCHITECTURE.md` all explain what it reveals.

The build scripts compile all sources on every run and delete their own output directory first. Compiled classes go under `build/`, which is git-ignored. The tests use a tiny in-repo harness, `TestKit`, rather than JUnit so there is no dependency resolution step.

## How to read the output

Each `DAY n` block reports:

- **Closing ledger balance** for both accounts, after that day's bookings and any overdraft fee, before the end-of-Day-6 interest capitalisation. On Day 6 the pre-capitalisation balance is printed under "Closing ledger balance" and the post-capitalisation balance under "Final closing ledger balance".
- **Available balance** = ledger balance minus active approved holds. Negative available is shown as a negative number (Day 5 for ACC-001).
- **Active holds** = sum of approved, unsettled authorizations. Auth-A is 200.00 on Days 2-3 and is released on Day 4; Auth-B is never approved.
- **Overdraft fees** = one line per fee assessment with the day, value date, trigger balance and post-fee balance. The only one is Day 5, ACC-001, AED 25.00, trigger -155.00, after fee -180.00.
- **Interest accrual** = that day's rounded daily memo, not yet a ledger entry. The final block on Day 6 shows the single capitalised credit per account.
- **Authorizations** = decisions/transitions that happened that day, or "no change" with the state as of that day. Day 1 is "none yet"; by Day 5 Auth-A is SETTLED and Auth-B is DECLINED.
- **Errors** = rejected business events. The only one is E6: `UNKNOWN_AUTHORIZATION`, Day 4, no funds moved.

A condensed view of the actual numbers:

| Day | ACC-001 closing | ACC-001 available | ACC-001 accrual | ACC-002 closing | ACC-002 accrual | Events / notes |
|---:|---:|---:|---:|---:|---:|---|
| 1 | AED 250.00 | AED 250.00 | AED 0.10 | BHD 0.000 | BHD 0.000 | E1 +1,200.00; E2 -950.00 |
| 2 | AED 250.00 | AED 50.00 | AED 0.10 | BHD 0.000 | BHD 0.000 | E3 Auth-A hold 200.00 approved; hold not ledger |
| 3 | AED 650.00 | AED 450.00 | AED 0.26 | BHD 0.000 | BHD 0.000 | E4 +400.00 |
| 4 | AED 465.00 | AED 465.00 | AED 0.19 | BHD 0.000 | BHD 0.000 | E5 Auth-A settles 185.00, hold released; E6 Auth-Z rejected |
| 5 | AED -180.00 | AED -180.00 | AED 0.00 | BHD 10.000 | BHD 0.004 | E7 -620.00; E8 Auth-B declined; E10 three BHD credits; fee -25.00 |
| 6 pre-cap | AED 440.00 | AED 440.00 | AED 0.18 | BHD 10.000 | BHD 0.004 | E9 +620.00 reversal |
| 6 final | **AED 440.83** | **AED 440.83** | | **BHD 10.008** | | capitalised: ACC-001 +AED 0.83, ACC-002 +BHD 0.008 |

At the end of Day 5, before any fee, the restated value-date closing balances for ACC-001 are:

| Value date | Balance |
|---:|---:|
| Day 1 | AED 250.00 |
| Day 2 | **AED -370.00** |
| Day 3 | AED 30.00 |
| Day 4 | AED -155.00 |
| Day 5 | AED -155.00 |

That Day 2 figure is -370.00 because E7 was posted on Day 5 with value_date Day 2. At the close of Day 2 itself, before E7 existed, the balance was +250.00. Day 2 is never reopened for a fee: the single fee is assessed at the close of Day 5, when E7 is actually booked and the closing balance first turns negative. After E9 is posted on Day 6 with value_date Day 2, the restated Day 2 view returns to +250.00, but the Day 5 fee remains.

## Acceptance criteria: verdicts

The full reasoning is in [`REJECTED.md`](REJECTED.md).

| # | Criterion | Verdict | Evidence |
|---:|---|---|---|
| 1 | Day 2 closing, evaluated end of Day 5 before fees, is AED -370.00 | Accepted (with timing qualifier) | Replay restatement block; `criterion 1 (accepted)` test in `LedgerTestSuite` |
| 2 | E7 causes exactly one overdraft fee, on Day 2 | **Refused** | Fee is Day 5, value_date Day 5, AED 25.00, trigger -155.00 -> -180.00 |
| 3 | Day 4 settlement of Auth-A must be accepted | Accepted | Auth-A SETTLED, debit -185.00, hold 200.00 released; `criterion 3 (accepted)` test |
| 4 | Unknown-auth settlement rejected, no funds leave | Accepted | E6 error `UNKNOWN_AUTHORIZATION`, zero entries, Day 4 stays 465.00 |
| 5 | If Auth-B approved, hold reduces available not ledger | Accepted as a rule; Auth-B is actually **declined** (-245.00 available after hypothetical hold) | Auth-A demonstrates the hold rule; `criterion 5` test |
| 6 | After E9, all balances and fees return to pre-E7 values | **Refused** | Fee remains; after E9 pre-interest is 440.00, final 440.83, not pre-E7 465.00 |
| 7 | Three BHD instalments each BHD 3.334 | **Refused** | 3 x 3.334 = 10.002, over-credits; actual 3.334 + 3.333 + 3.333 = 10.000 |
| 8 | Rounded-daily remainder is discarded | **Refused** | ACC-001 daily rounded sum = 0.83, credited 0.83; single rounding would give 0.82 and violate the sum rule |

## The deliberately failing test

[`src/test/java/ledger/FailingDesignTension.java`](src/test/java/ledger/FailingDesignTension.java) asserts that, because E9 (posted Day 6, value_date Day 2) makes the final value-date view of Day 5 positive, Day 5 should have accrued AED 0.18 rather than AED 0.00. Against this engine it fails: the actual Day 5 accrual is 0.00, the capitalised total is AED 0.83, and the restated view would have made the total AED 1.01 (or more, if the Day 5 fee were also revisited). The inline comment in the test explains the alternatives. I keep the failure visible because the choice not to restate closed days is a real limitation of the design, not an oversight.

## Repository map

```
src/main/java/ledger/
  Currency.java        AED (2 dp, 100 fils) and BHD (3 dp, 1000 mils)
  Money.java           immutable integer minor-unit value, parsing and formatting
  Account.java         account id, currency, zero opening balance
  Event.java           immutable input event (posting day, value date, kind, ...)
  LedgerEntry.java     immutable append-only ledger row
  Authorization.java   APPROVED / DECLINED / SETTLED state record
  AuthTransition.java  journal of authorization decisions and transitions
  FeeAssessment.java   one fee assessment with trigger and post-fee balance
  DailyAccrual.java    one day's interest memo
  ErrorRecord.java     rejected business event
  DayReport.java       per-day snapshot for reporting and tests
  LedgerEngine.java    replay loop, balances, fees, interest, auth, reversal
  EventStream.java     the fixed accounts and E1..E10
  Replay.java          report formatting and main()
src/test/java/ledger/
  TestKit.java              small assertion/runner helper (no JUnit)
  LedgerTestSuite.java      62 passing tests, grouped by rule and criterion
  FailingDesignTension.java the one deliberate failing test
scripts/
  compile-main.sh      javac src/main/java into build/classes/main
  compile-tests.sh     compile tests against main classes
run.sh                 compile main and print the replay
test.sh                compile and run the 62-test suite
failing-test.sh        compile and run the deliberate failing test
docs/architecture-and-trade-offs.pdf   Architecture & Trade-offs Document (4 pages, A4)
docs/architecture-and-trade-offs.html  HTML source used to render that PDF
README.md              this file: how to run and read the replay
NUMBERS.md             every constant, why that value and not half, and key derivations
AMBIGUITIES.md         24 ambiguities and how each was resolved
REJECTED.md            refused criteria, accepted-with-qualifier criteria, abandoned approaches
ARCHITECTURE.md        design and trade-offs in more depth
WORKLOG.md             timestamped session log for the Java implementation
```

## Design in one paragraph

Money is stored as `long` integer minor units (fils/mils) inside an immutable `Money`; there is no floating point anywhere. Events and ledger entries have only `final` fields, and the entry log is append-only; balances are derived from entries by value-date and posting-day filters, not stored on the account. Replay processes Days 1-6 by posting day, stream order inside the day. At each close, a strictly negative closing balance triggers at most one overdraft fee (AED 25.00, value_date = that day); then each positive closing balance earns a rounded daily interest memo at 0.04%, and all memos are capitalised as one credit per account at the end of Day 6. Holds affect available balance only. Settlements require an active authorization, settle for the actual amount and release the full hold; unknown or inactive authorizations are rejected with no ledger effect. Reversals append the opposite of the target event's own entries; they do not refund later fees. More detail, including why each alternative was dropped, is in [`ARCHITECTURE.md`](ARCHITECTURE.md).

## Environment

Written and tested on macOS with OpenJDK 1.8.0_312 (`javac 1.8.0_312`); the code uses only Java 8 language and library features. Maven 3.8.3 and Gradle 7.3.1 happen to be installed on this machine, but the build does not use them. No network access, environment variables or data files are required.
