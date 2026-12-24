# AMBIGUITIES

These are the places where the brief can be read in more than one way. Each entry gives the options I saw, the resolution I chose, why, and where it shows up in the output. A short list would be dishonest; several of these directly decide numbers in the replay.

## 1. What does the "Day N" on an event mean?

**Options.** (a) The day the event is posted/received; the separate `value_date` is the accounting date. (b) The event is effective on that day and `value_date` is redundant.

**Resolution.** "Day N" is the posting day. Value date is a separate field. E7 is posted Day 5 with `value_date` Day 2; E9 is posted Day 6 with `value_date` Day 2. The recaps in the event descriptions ("value_date Day ...") make no sense if the two are the same.

**Where it bites.** The Day 2 close is +250.00; at the end of Day 5 the restated Day 2 view is -370.00; the fee is assessed on Day 5, not Day 2. See `REJECTED.md` criterion 2.

## 2. When is an overdraft fee "assessed", with backdated events in the stream?

**Options.** (a) At the close of each posting day, on the entries actually booked by then; closed days are never reopened for fees. (b) At the end of the window, recompute every day's value-date closing balance and assess a fee for each negative day. (c) Hybrid: at the end of each posting day, re-close all earlier value dates too.

**Resolution.** (a). At the close of Day D, the trigger is the sum of entries with `value_date <= D` that have been posted by D. Day 5 is the first close at which that sum is negative for ACC-001: -155.00. The fee is posted and valued Day 5. Day 2 already closed at +250.00 and is not reopened.

**Why.** Option (b) would assess fees on Days 2, 4 and 5 as of the end of Day 5 (-370.00, -155.00, -155.00), contradicting "once per day" reasoning that expects a single consequence. Option (c) is circular if the fee's own value date (Day 2) enters the Day 2 balance: -370.00 minus a fee makes the balance different, which can change later closes. Close-of-day is the only rule I can run without inventing a reopening policy. The cost is the deliberate failing test in section 16.

## 3. Does a fee booked on Day 5 with value_date Day 5 change the Day 2 restated view?

**Options.** (a) No: filter by `value_date <= Day 2`. (b) Yes, because it was assessed later than Day 2.

**Resolution.** (a). The restated Day 2 view uses value date, so a Day 5 fee is excluded. Day 2 stays -370.00 both before and after Day 5's fee. Criterion 1's "before any fee is assessed" is therefore true either way, but the engine computes it explicitly with fees excluded as well.

## 4. E10 is listed after E9 but carries Day 5. Which clock wins?

**Options.** (a) Bucket by posting day, preserving stream order inside a day. E10 is processed on Day 5 after E8; E9 on Day 6. (b) Strict list position: E10 arrives after E9, effectively after the Day 6 close.

**Resolution.** (a). The event's own day is Day 5; E10 has `value_date` Day 5. Under (b), ACC-002 would miss Day 5's close and its 10.000 would not earn the Day 5 accrual of 0.004 unless the engine retroactively restated Day 5 interest. E10 is on ACC-002 and E9 on ACC-001, so the flip changes no ACC-001 number; for ACC-002 it is the difference between total interest 0.008 and 0.004.

**Where it bites.** ACC-002 final BHD 10.008; Day 5 and Day 6 accruals both 0.004.

## 5. Which ledger balance does an authorization check use when an earlier event was backdated?

**Options.** (a) Current ledger: all entries posted so far, whatever their value date. (b) Only entries whose value date equals the posting day. (c) Ignore backdated entries until their value date next occurs.

**Resolution.** (a). When E8 is processed on Day 5, E7 has already been posted as a debit of 620.00. The ledger is 465.00 - 620.00 = -155.00. Available after a 90.00 hold would be -245.00, below zero, so Auth-B is **declined**. Option (c) is meaningless because E7's value date (Day 2) is already in the past. Option (b) would ignore a booked debit in an authorization decision, which would let the customer spend money the ledger says is gone.

## 6. What counts as an active hold?

**Options.** Approved and not yet settled/released; or every authorization record ever seen; or only holds with some expiry.

**Resolution.** Approved and not yet settled/released, with no expiry rule. Declined authorizations are kept as records for reporting but are not active holds. On settlement the full hold is released. In this stream Auth-A's hold is active on Days 2-4 morning and gone at the Day 4 close; Auth-B was declined, so no Auth-B hold exists; nothing is active at Day 5 or Day 6 close. Auth-B's "never settled inside the window" is therefore true but understates it: it was never approved.

## 7. Partial settlement: Auth-A is authorized for 200.00 but settles for 185.00.

**Options.** (a) Accept because the settlement is <= the active hold; book 185.00 and release the full 200.00 hold. (b) Reject because settlement does not equal the hold. (c) Accept, book 185.00, and keep the remaining 15.00 held until some later action.

**Resolution.** (a). Card-style partial capture is the ordinary reading; the unused 15.00 reservation has no remaining purpose once the authorization settles. After Day 4 the ledger is 465.00, active holds 0.00, available 465.00. Keeping 15.00 held gives available 450.00 with no rule to release it later.

## 8. Settlement for more than the hold, or against a declined/settled authorization.

Not present in the stream, but the engine has to do something. **Resolution:** reject with `SETTLEMENT_EXCEEDS_HOLD`, `AUTH_NOT_ACTIVE` or `AUTH_ACCOUNT_MISMATCH`, leave the ledger untouched. Alternative would be to let a settlement exceed the hold and allow an overdraft, or to auto-create an authorization; both weaken the authorization check. These paths are implemented as errors rather than exceptions so replay can continue.

## 9. Unknown authorization ID on E6: reject, or treat as a normal debit?

**Options.** (a) Reject the settlement and record an error; no funds move. (b) Book a debit because the money is requested. (c) Auto-create Auth-Z.

**Resolution.** (a), as criterion 4 requires. E6 produces an `UNKNOWN_AUTHORIZATION` error, no ledger entry, and Day 4 closes at 465.00 rather than 285.00. The authorization record for Auth-Z is not created; tests assert it is absent. I did not want a lookup miss to become an implicit authorization.

## 10. What exactly does a reversal reverse?

**Options.** (a) Only the target event's own posted ledger entries: E7's -620.00 becomes an appended +620.00, while later consequences such as the Day 5 fee and earlier daily accruals stay. (b) Everything that would have been different if E7 had never happened: also refund the fee and restate interest. (c) Edit or delete E7.

**Resolution.** (a). Append-only rules out (c). Option (b) is what criterion 6 asks for and I refuse it: it requires a fee-refund rule not in the brief and turns closed-day interest into a restatement exercise. E9 uses its own stated `value_date` (Day 2), not E7's posting day. It is a single reversal; a second reversal of E7 would error `ALREADY_REVERSED`.

## 11. Does the overdraft fee apply to a BHD account, and in which currency?

**Options.** (a) Fee schedule is AED-only; ACC-002 can never be charged an AED fee. (b) Apply the same nominal 25 units in the account's own currency (25.000 BHD for a negative BHD close). (c) Convert AED 25.00 to BHD using some FX rate and charge that.

**Resolution.** (b). The brief states "AED 25.00" because the account that overdraws is AED; it gives no FX rate for (c), and inventing one adds a constant not in the brief. In this stream ACC-002 never closes negative, so no BHD fee exists and the choice has zero effect on the output. If ACC-002 had been negative, I would want an explicit product decision before booking 25.000 BHD.

## 12. Intraday negative balance versus closing balance; can a fee trigger twice?

**Options.** (a) Assess once at each day's close only if that day's closing ledger balance is negative; no fee for an intraday dip that recovers by close. (b) Assess on any negative balance at any moment; if the fee pushes the balance further negative, assess again.

**Resolution.** (a). The brief says "that day's closing ledger balance", so only the close matters, and "once per day per account" caps it at one even if the fee makes the balance more negative. A fee can only deepen a close that was already negative; if the pre-fee close is zero or positive, no fee is triggered, so the fee can never by itself turn a non-negative close into a negative one. In this stream the only pre-fee negative close is Day 5 (-155.00); the fee worsens it to -180.00 and stops.

## 13. Is interest simple or compounding? Does a fee or the final credit feed the accrual base?

**Options.** (a) Simple daily accrual on each day's closing ledger balance after fees and before the end-of-Day-6 capitalisation; daily accruals are memo entries until the single Day 6 credit, so they do not compound day to day. (b) Add each day's interest to the ledger immediately and accrue on the growing balance. (c) Include the final capitalisation credit in the Day 6 base.

**Resolution.** (a). The brief says accruals capitalise as a single credit at end of Day 6, so they cannot be in the ledger on Days 1-5. The Day 5 fee is already in the ledger at the Day 5 close, so Day 5's base is -180.00 (not positive, so 0.00 anyway) and Day 6's base is 440.00, after the fee. The Day 6 credit is excluded from Day 6's own base to avoid circularity; here the rounded result happens to be 0.18 either way.

## 14. How is each daily interest amount rounded, and what happens to the rounding residue?

**Options.** (a) Round each day's accrual to the account's minor unit (half away from zero); capitalise the exact sum of those rounded amounts. (b) Keep exact fractions and round only the final total. (c) Round each day, then round/unrounded total again and discard any cent difference.

**Resolution.** (a). The brief says rounded daily accruals must sum exactly to the capitalised total. ACC-001's daily accruals are 0.10, 0.10, 0.26, 0.19, 0.00, 0.18; sum 0.83. Exact fractions sum to 0.822, which would round to 0.82, so (b) and (c) violate the rule or discard 0.01. The engine never computes an independently rounded total to fight with; the capitalised credit is the sum of the recorded daily amounts. ACC-002: 0.004 + 0.004 = 0.008.

## 15. Rounding mode and tie-breaking.

**Options.** Half-up, half-even (banker's), truncate toward zero, floor, ceiling.

**Resolution.** Half away from zero, implemented with integer arithmetic. No daily accrual in this stream lands exactly on half a minor unit: 0.10, 0.10, 0.26, 0.186, 0, 0.176 and BHD 0.004, 0.004. So half-up and half-even agree on every actual number; I chose half-away because it is easier to explain. Truncation would not agree (0.186 -> 0.18, 0.176 -> 0.17, total 0.81) and is rejected.

## 16. Do backdated events cause already-recorded daily accruals to be restated?

**Options.** (a) No. Each day's accrual is fixed at its close on the balance then known; E9 arriving on Day 6 changes the value-date views but does not reopen Day 5's accrual. (b) Yes. Recompute all days' accruals at the end of Day 6 using the final value-date balances; E9's Day 2 value date makes Day 5 look positive (440.00 after the fee), so Day 5 would earn 0.18.

**Resolution.** (a), path-dependent close-of-day. The engine records Day 5 accrual 0.00 on the -180.00 closing balance and never revisits it. Under (b), ACC-001's accruals would be 0.10, 0.10, 0.26, 0.19, 0.18, 0.18, summing to 1.01 rather than 0.83. Restating also raises the question of whether the Day 5 fee should be refunded when restated Day 5 becomes positive (that would push the total to 1.03 in one reading, because the no-fee 465.00 balance earns 0.186 -> 0.19).

**Why.** I chose (a) because it keeps every day's close as history and avoids a feedback loop between restated balances, fees and interest. The cost is explicit: `src/test/java/ledger/FailingDesignTension.java` asserts the restated Day 5 accrual of AED 0.18 and fails against the actual AED 0.00. It is the one failing test in the repo, on purpose. The tension is the most likely live-defence question, so it should not be hidden.

## 17. E10: what does "three equal instalments" mean when 10.000 / 3 is not a 3-decimal number?

**Options.** (a) Three entries that differ by at most one minor unit and sum to 10000: 3.334, 3.333, 3.333. (b) Each 3.334: sums to 10.002. (c) Each 3.333: sums to 9.999, with or without a separate 0.001 residual entry. (d) Keep fractional mils internally and round later.

**Resolution.** (a). (b) over-credits, (c) under-credits or creates a fourth entry not described, (d) contradicts BHD's 3-decimal storage precision. Earlier instalments get the remainder; all are posted Day 5 with value_date Day 5, so order has no interest effect here.

## 18. Are the three E10 instalments posted on three different days?

**Options.** (a) All three on Day 5, because the event's stated posting day and value_date are both Day 5. (b) One per day starting Day 5 (which would spill past the window), (c) one per day implied by some instalment schedule that is not in the brief.

**Resolution.** (a). There is only one date pair for E10. Inventing a schedule would change ACC-002's daily balances and interest; on all-Day-5, it earns 0.004 on Day 5 and 0.004 on Day 6. If a real product wanted one instalment per day, it would need one event or explicit dates per instalment.

## 19. Does "available balance" use ledger balance before or after the current day's fee at authorization time?

On Day 5, E8 occurs before the close-of-day fee exists. **Resolution:** ledger balance from entries posted before E8, i.e. -155.00; no Day 5 fee yet. Even if the fee were applied first, -180.00 - 90.00 = -270.00 is still negative, so the decision does not change. In general I check authorization when the event is processed, not after the close; a later fee can make available negative (as it does here: -180.00 at Day 5 close).

## 20. What is the closing balance reported for Day 6: before or after the interest credit?

**Resolution.** Both, clearly labelled. The Day 6 close before capitalisation is 440.00 (ACC-001) and 10.000 (ACC-002); the final closing balances after the single end-of-Day-6 credit are 440.83 and 10.008. The report prints the pre-capitalisation balance under "Closing ledger balance" and the final balance under "Final closing ledger balance". Tests use the pre-capitalisation Day 6 figure as the accrual base and the final figures for end-of-window balances.

## 21. Does "available balance" include accrued but uncapitalised interest?

**Resolution.** No. Accruals are memorandum until the end-of-Day-6 credit. So available equals ledger minus active holds and ignores the accrual. After the credit is booked, available includes it; final available is 440.83 and 10.008 with no active holds. Before capitalisation on Day 6 it is 440.00 and 10.000.

## 22. Do rejected/declined events mutate or disappear?

**Resolution.** No. E6 remains in the event list, with an `ErrorRecord` beside it; E8 remains in the event list and has an authorization record with status `DECLINED`. No ledger entry is generated for either. Tests check `entriesForEvent("E6").isEmpty()` and `entriesForEvent("E8").isEmpty()` while the events themselves are still present and immutable.

## 23. What if a reversal targets an event that produced no entries, or a second reversal?

Out of stream, decided for determinism: error `NOTHING_TO_REVERSE` / `ALREADY_REVERSED`, no entry. Reversing a settlement would reverse its debit entry but does not reopen the settled authorization or re-create a hold; there is no such event in this stream. This is a deliberate limitation, not hidden behaviour.

## 24. Validation errors versus business errors.

Missing accounts, currency mismatches and malformed amounts raise exceptions at construction/parse time (these are programming errors against the fixed stream). Business-rule failures during replay (unknown auth, insufficient available, duplicate authorization, already reversed) are recorded in `engine.errors()` with day, event ID, code and message, and replay continues. E6 is the only error in the supplied stream; E8's decline is reported as an authorization state, not as an error, because a declined authorization is a normal outcome. The printed output has both an `Authorizations` line and an `Errors` line so this distinction is visible.
