# REJECTED

This file separates three things: acceptance criteria I refuse, acceptance criteria I accept (including the two that need a qualifier), and design approaches I tried or considered and dropped.

The replay output in `README.md` and the passing tests in `src/test/java/ledger/LedgerTestSuite.java` are the evidence for every number below.

## Verdict on the eight acceptance criteria

| # | Criterion (short form) | Verdict |
|---|---|---|
| 1 | Day 2 closing balance, evaluated at end of Day 5 before fees, is AED -370.00 | **Accepted** (with a timing qualifier) |
| 2 | E7 causes exactly one overdraft fee, assessed on Day 2 | **Refused** |
| 3 | Day 4 settlement of Auth-A must be accepted | **Accepted** |
| 4 | Settlement with an authorization ID not in the ledger must be rejected, no funds leave | **Accepted** |
| 5 | If Auth-B is approved, its hold reduces available but not ledger balance | **Accepted as a rule** (antecedent is false here: Auth-B is declined) |
| 6 | After E9, all balances and fees return to their pre-E7 values | **Refused** |
| 7 | The three BHD instalments must each be BHD 3.334 | **Refused** |
| 8 | If rounded daily accruals do not sum to the capitalised total, the remainder is discarded | **Refused** |

## Refused criteria

### Criterion 2: "E7 causes exactly one overdraft fee to be assessed, on Day 2."

**Refused.** E7 is *posted* on Day 5 with `value_date` Day 2. The fee is triggered at a day's close, using the entries booked by that close. At the close of Day 2, E7 did not exist yet: the Day 2 closing balance was AED 250.00 (1,200.00 - 950.00), not negative, so no fee. Auth-A's AED 200.00 hold is not a ledger entry and cannot make the ledger balance negative.

At the close of Day 5, E7 has arrived. The balance for entries with `value_date <= Day 5` is:

```
E1  +1,200.00
E2    -950.00
E4    +400.00
E5    -185.00
E7    -620.00
--------------
       -155.00
```

That is the first negative closing balance in processing order. The fee is assessed once at that close: AED 25.00, posted Day 5, `value_date` Day 5. The closing balance becomes AED -180.00. No further fee is assessed on Day 6 because Day 6 closes at AED 440.00 before interest capitalisation; and E9 does not refund the fee (see criterion 6).

The AED -370.00 figure is a *restated value-date view* of Day 2, evaluated after E7 arrived and before any fee. It is not a time machine for the fee trigger. If fees were recomputed retroactively by value date at the end of Day 5, Days 2 (-370.00), 4 (-155.00) and 5 (-155.00) would all close negative, which contradicts "exactly one ... on Day 2" anyway. A Day 2 fee booked with `value_date` Day 2 would also make the post-fee Day 2 closing -395.00, not -370.00.

**Correct statement:** E7 causes exactly one overdraft fee, assessed at the close of Day 5 on ACC-001, for AED 25.00, booked with `posted_day = 5` and `value_date = 5`.

### Criterion 6: "After E9, all balances and fees return to their pre-E7 values."

**Refused.** Before E7, at the close of Day 4, ACC-001 had AED 465.00 and zero fees. E9 is a reversal credit of AED 620.00, posted Day 6 with `value_date` Day 2. It cancels E7's principal for value-date purposes, but it reverses only E7's own ledger entry. The Day 5 fee is a separate entry created by a later close; no rule says a reversal claws back fees.

After E9 and before interest capitalisation, ACC-001 is at:

```
pre-fee principal after E9:  465.00
Day 5 overdraft fee:         -25.00
-----------------------------------
                             440.00
```

The fee remains in `engine.fees()` and in the entry log, so fees have not returned to their pre-E7 value (zero). After the Day 6 interest credit the balance is AED 440.83, not AED 465.00 and not the pre-E7 accrued-interest position either. The interest accruals also do not return to their pre-E7 path: ACC-001 accrued 0.65 through Day 4 and ends at 0.83 capitalised; Day 5 earned 0.00 because the balance at that close was negative.

Making this criterion true would require appending a fee refund or secretly deleting/reducing the fee. Appending a fee credit is not in the event stream or rules, and deleting the fee would violate append-only. I refuse the criterion rather than hide a refund rule in the implementation.

**Correct statement:** E9 restores E7's AED 620.00 principal after Day 6, but the Day 5 fee of AED 25.00 remains; the final ACC-001 balance is AED 440.83, not the pre-E7 state.

### Criterion 7: "The three BHD instalments in E10 must each be BHD 3.334."

**Refused.** Three instalments of BHD 3.334 would credit BHD 10.002, not the stated BHD 10.000. In mils, 3 x 3334 = 10002, which is two mils more than 10000. That over-credits the customer.

BHD has three decimal places. 10.000 / 3 is 3.33333..., so three exact, identically sized instalments cannot be represented in BHD's smallest unit. The total-preserving split is:

```
10000 mils / 3 = 3333 remainder 1
3.334 + 3.333 + 3.333 = 10.000
```

The first instalment receives the extra mil. All three are posted Day 5 with `value_date` Day 5. Three instalments of 3.333 would be short by 0.001 (9.999); a 3.333 x 3 split plus a separate 0.001 residual would preserve the total but adds a fourth posting and is not "three instalments". The first-gets-remainder rule is deterministic and, because all three share one date, the order has no financial effect here.

**Correct statement:** E10 is split into BHD 3.334, BHD 3.333 and BHD 3.333; they sum to BHD 10.000. Each is not 3.334.

### Criterion 8: "If the rounded daily interest accruals do not sum to the capitalised total, the remainder is discarded."

**Refused.** The rule says the rounded daily accruals *must sum exactly* to the capitalised total. Discarding a remainder breaks that invariant. It also silently takes money from the customer.

ACC-001 is the live example:

```
Day 1: 250.00 * 0.0004 = 0.100  -> 0.10
Day 2: 250.00 * 0.0004 = 0.100  -> 0.10
Day 3: 650.00 * 0.0004 = 0.260  -> 0.26
Day 4: 465.00 * 0.0004 = 0.186  -> 0.19
Day 5: -180.00: not positive    -> 0.00
Day 6: 440.00 * 0.0004 = 0.176  -> 0.18
                                      ----
rounded daily accruals sum:           0.83
unrounded sum:                         0.822 -> a single rounding gives 0.82
difference:                            0.01
```

Discarding the "remainder" would capitalise AED 0.82 against recorded daily accruals of AED 0.83, leaving a 0.01 discrepancy. My design does not round an independently computed total at all: the capitalised credit is the exact arithmetic sum of the already-rounded daily accruals (83 fils), so the sum condition holds by construction and nothing is discarded. For ACC-002, BHD 0.004 + 0.004 = BHD 0.008, with no discrepancy.

**Correct statement:** The capitalised credit equals the sum of the rounded daily accruals: AED 0.83 for ACC-001 and BHD 0.008 for ACC-002. No remainder is discarded; if a separate total were computed, any residual would have to be allocated to an accrual, not thrown away.

## Accepted criteria, including the qualified ones

### Criterion 1: accepted, with the timing qualifier

Evaluated at the end of Day 5, using entries booked through Day 5 and `value_date <= Day 2`, before any fee:

```
E1  +1,200.00
E2    -950.00
E7    -620.00
--------------
       -370.00
```

E3 is an authorization hold, not a ledger entry. E6 was rejected. E9 is posted Day 6, so it is not visible at the end of Day 5. The Day 5 fee has `value_date` Day 5, so it would not change the Day 2 view in any case. The answer is AED -370.00.

Qualifier: the balance printed at the close of Day 2 itself was AED 250.00. The -370.00 depends on being evaluated after E7 arrived. After E9 is posted on Day 6, the same restated Day 2 value-date view becomes AED 250.00 again. This is exactly why I refuse criterion 2: reporting restatement and fee-time assessment are not the same clock.

### Criterion 3: accepted

At Day 2, Auth-A's AED 200.00 hold leaves available balance AED 250.00 - 200.00 = AED 50.00, which is >= 0, so it is approved. At Day 4 the ledger is AED 650.00 before settlement; the active Auth-A hold is AED 200.00. The settlement is for AED 185.00, which does not exceed the hold. The engine books a debit of AED 185.00 and releases the full AED 200.00 hold. Ledger after: 650.00 - 185.00 = AED 465.00. Available after: AED 465.00. No available-balance breach occurs. Accepted.

### Criterion 4: accepted

E6 references Auth-Z, which has no authorization record. The engine records `UNKNOWN_AUTHORIZATION` for E6 on Day 4, appends no ledger entry, and leaves Day 4 closing at AED 465.00 instead of the AED 285.00 it would have shown if the 180.00 debit had been posted. It does not auto-create Auth-Z and does not treat the settlement as an unauthenticated debit. Accepted.

### Criterion 5: accepted as a rule, but Auth-B is never approved

The rule itself is true in my design: a hold changes available balance (`ledger - active holds`) and never creates a ledger entry. The approved Auth-A shows it on Day 2: ledger stays AED 250.00, active hold is AED 200.00, available drops to AED 50.00.

But the conditional's antecedent is false in this replay. When E8 is processed on Day 5, the ledger is already AED -155.00 after E7; the active hold is zero. Applying the AED 90.00 hold would give available of -155.00 - 90.00 = AED -245.00, below zero, so Auth-B is **declined** and no hold is applied. It is not merely "never settled" (as the brief notes); it never became active. If a reader treats the criterion as asserting Auth-B's approval, that assertion is wrong; the hold rule it describes is not.

## Approaches abandoned

These are the roads I went down or seriously weighed and then backed out of. Some were rejected on paper before coding; the Day 1 authorization-output bug and the E10/E9 ordering were caught by running the replay, not by reasoning alone.

1. **Floating-point money.** Dropped before the first commit. `0.1 + 0.2` problems and non-terminating 10/3 are exactly the hazards this exercise is testing. I used integer minor units (fils and mils) and never convert through float or double. `BigDecimal` would also work; integers are simpler and make the rounding rules explicit.

2. **A mutable `balance` field on each account.** Dropped. If balance is stored and edited, a reversal has to decide whether to edit the debit (forbidden) or trust a running total that can drift from the log. I derive every balance by summing immutable entries with explicit value-date and posting-day filters. That costs a little speed and buys restatement queries, auditability, and a simple append-only rule. This is an in-memory exercise; O(n) scans are fine at six days and ten events.

3. **Deleting E7 or mutating it to zero on E9.** Never implemented. The whole point of append-only is that E7 stays a DEBIT of AED -620.00 and E9 appears as a separate +620.00 entry. Tests assert that the E7 entry object is still present and unchanged after replay.

4. **Retroactive fee recomputation.** Tried on paper and abandoned. If at the end of Day 5 I re-close Days 1-5 by value date after E7, Days 2, 4 and 5 are all negative (-370.00, -155.00, -155.00). That produces up to three fees, not "exactly one on Day 2". Making a Day 2 fee's value date Day 2 also feeds back into the balance used to test Day 2, and then Day 4 and Day 5 close differently again. The only non-circular rule I could defend is: assess once at the close of the posting day, on what is booked then, and never reopen a closed day for fees. That is what the engine does. It also means the Day 2 -370.00 restatement is a reporting view only.

5. **Restating closed-day interest accruals after E9.** The big one. Restating would give Day 5 a positive accrual (AED 0.18) and ACC-001 a capitalised total of AED 1.01 instead of AED 0.83, because E9's Day 2 value date makes the final value-date Day 5 close positive. I did not do it. Once a day is closed, its accrual is history; reopening it forces a policy for the Day 5 fee (does the fee itself get undone when the restated Day 5 is positive?) and for any accrual already reported. The deliberately failing test in `src/test/java/ledger/FailingDesignTension.java` asserts the restated answer and fails against the engine, so this choice stays visible rather than being buried.

6. **Rounding the unrounded total once and discarding the 0.01.** Abandoned in favour of the criterion-8 refusal above. It would have made ACC-001 capitalise 0.82 against 0.83 of recorded daily accruals.

7. **Splitting E10 as 3.334 x 3.** Abandoned immediately because it credits 10.002 against a 10.000 event. Splitting as 3.333 x 3 and adding a separate 0.001 adjustment was also dropped: the brief says three instalments, not four entries. A largest-remainder split into three entries is the smallest change that keeps both the count and the total.

8. **Letting E10 fall after Day 6 because it appears after E9 in the list.** Considered when I noticed the event list order and the day labels disagree. If list position were a wall-clock arrival, E10 (Day 5) would arrive after the Day 6 close and ACC-002 would miss its Day 5 interest unless I retroactively restated it. I bucket by the stated posting day, so E10 is processed on Day 5 and ACC-002 earns 0.004 on both Day 5 and Day 6. E9 and E10 touch different accounts, so no ACC-001 number depends on this choice.

9. **Treating a settlement as automatically valid because a debit is "just a debit".** Dropped after writing the unknown-auth path. E6 would have moved 180.00 out of ACC-001 with no authorization. The error path is now tested explicitly, including that no entry is produced.

10. **Leaving the whole 200.00 hold attached after Auth-A settles for 185.00.** Dropped. A settlement ends the hold; the actual 185.00 is booked and the full 200.00 reservation is released, so the unused 15.00 is available again on Day 4. Keeping 15.00 held would make available 450.00 instead of 465.00 with no rule supporting it.

11. **Treating Auth-B as approved because holds do not touch ledger balance.** Dropped after computing available: ledger -155.00, hold 90.00, available after -245.00. Approval only looks at available, not ledger alone.

12. **Putting the deliberately failing test in the passing suite.** The Java version puts it in a separate class, `ledger.FailingDesignTension`, which `LedgerTestSuite` never calls. `./test.sh` stays green; `./failing-test.sh` compiles the same test tree and runs that class explicitly, where the assertion fails with exit code 1. This is not a hidden skip: the class is in the repository, the README gives the command and expected failure, and the failure is the assertion itself, not a loading error.
