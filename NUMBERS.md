# NUMBERS

Every number in the replay is either fixed by the brief or chosen and justified here. "Not half" means: why this magnitude and not a smaller or larger one that would still look plausible. Where the brief fixes a value, I still spell out what halving it would do, because the live defence will ask.

## 1. Constants fixed by the brief

| Constant | Value used | Where it lives | Why this value, and what halving it would do |
|---|---|---|---|
| Window | Days 1-6 inclusive, 6 day-closes | `LedgerEngine.DAY_START = 1`, `LedgerEngine.DAY_END = 6` | Six daily closes and six accrual slots. Three days would stop before E4-E9; twelve would invent periods with no rule or event. |
| Accounts | ACC-001 (AED), ACC-002 (BHD) | `EventStream.java` | Fixed. ACC-001 carries the fee and the backdated debit/reversal; ACC-002 isolates the BHD precision and instalment split. |
| Opening balances | AED 0.00 and BHD 0.000 | `EventStream.accounts()` | Fixed. Starting non-zero would change every closing balance and was not given. |
| AED precision | 2 decimal places, 100 fils = AED 1.00 | `Currency.AED(2, 100)` | Fixed. Halving to 1 dp would round every daily accrual to 0.1 AED and the fee to a coarse 25.0: Day 3 0.26 becomes 0.3, Day 4 0.186 becomes 0.2, Day 6 0.176 becomes 0.2, and the sum becomes 0.9 instead of 0.83. It also cannot represent a fils, the currency's actual smallest unit. |
| BHD precision | 3 decimal places, 1000 mils = BHD 1.000 | `Currency.BHD(3, 1000)` | Fixed. Halving to 2 dp would make BHD 0.004 daily interest round to 0.00 on both Day 5 and Day 6; ACC-002 would earn nothing. It would also make E10's 10.000 split look like 3.33 + 3.33 + 3.34 and hide the 0.001 residual problem. |
| Overdraft fee | AED 25.00 = 2500 fils, at most once per account per day | `OVERDRAFT_FEE_MAJOR = 25`; `feeMinor = 25 * currency.minorPerUnit()` | Fixed by "AED 25.00". Not half: 12.50 would halve the policy penalty and move Day 5 closing from -180.00 to -167.50; it would still not create a second fee, so halving is not a harmless rounding choice. Fee is assessed only when the day's closing balance is strictly below 0.00. |
| Daily interest rate | 0.04% per day = 4 / 10000 = 1 / 2500 | `DAILY_INTEREST_NUMERATOR = 4`, `DAILY_INTEREST_DENOMINATOR = 10_000L` | Fixed. Halving to 0.02% (2 / 10000) would roughly halve every accrual: e.g. Day 4 AED 0.186 becomes 0.093 -> 0.09, not 0.19. Stored as an exact rational; no float or repeating decimal. |
| Interest applies to | positive balances only (strictly > 0) | `accrueDailyInterest()` | Fixed by "positive balances only". Zero earns nothing; negative earns nothing and is not charged negative interest. ACC-002's first four days are zero and earn BHD 0.000; ACC-001's Day 5 is -180.00 and earns AED 0.00. |
| E10 total and count | BHD 10.000 total, 3 instalments | `EventStream.java` | Fixed. 10000 mils split three ways drives the whole instalment design. |
| Capitalisation timing | one credit per account at end of Day 6 | `replay()` after Day 6 close | Fixed by "single credit at end of Day 6". Daily accruals are memorandum entries until then; they do not compound inside Days 1-6. |
| E7 / E9 dates | E7 posted Day 5, value_date Day 2; E9 posted Day 6, value_date Day 2; E9 reverses E7 | `EventStream.java` | Fixed. These dates create the value-date versus posting-day tension. |
| Auth-A | hold AED 200.00 on Day 2; settled for AED 185.00 on Day 4 | `EventStream.java` | Fixed. The AED 15.00 difference between hold and settlement is released on settlement, not left held. |
| Auth-B | hold AED 90.00 on Day 5, never settled | `EventStream.java` | Fixed amount; my engine goes one step further and declines it because available would be -245.00. It is not an active hold in the window. |
| Auth-Z settlement | AED 180.00 on Day 4, no authorization exists | `EventStream.java` | Fixed. Rejection keeps Day 4 at 465.00; acceptance would have produced 285.00. |

## 2. Constants I chose

| Constant / choice | Value used | Where | Why this value, and why not half / something adjacent |
|---|---|---|---|
| Money representation | signed integer minor units | `ledger/Money.java` | 1 unit = 0.01 AED or 0.001 BHD. No float and no `BigDecimal` rounding context to misconfigure; the value is a `long` in minor units. A smaller unit does not exist for these currencies; a larger one loses legal precision. |
| Instalment allocation | base = 3333 mils, remainder 1 mil; order [3.334, 3.333, 3.333] | `splitInstalments()` | 10000 / 3 = 3333 remainder 1 (`/` and `%` in Java). Earlier parts get the extra minor unit. Why not each 3.334: 3 x 3.334 = 10.002, over by 0.002. Why not each 3.333: 9.999, short by 0.001. Why first and not last: purely deterministic convention; all three post on Day 5, so no balance or interest depends on order. |
| Rounding mode for daily interest | round half away from zero, to 1 minor unit | `roundHalfAway()` | For positive balances this is ordinary half-up. It is simple to state and test. Truncation would give Day 4 AED 0.18 and Day 6 AED 0.17, a daily sum of AED 0.81 rather than 0.83; that silently shortens the customer's interest. Banker's rounding would give the same answers here because no accrual lands exactly on half a minor unit, but half-up is easier to defend in a live walkthrough. |
| Rounding threshold | numerator + denominator / 2, denominator 10000 (i.e. 5000) | `roundHalfAway()` | Exact integer arithmetic for the 0.04% rate. No epsilon and no float tolerance. |
| Capitalised total basis | exact sum of the six reduced daily accruals, no second rounding | `replay()` | ACC-001: 10 + 10 + 26 + 19 + 0 + 18 = 83 fils = AED 0.83. The unrounded daily amounts sum to 0.822; rounding that once would give 0.82, leaving a 0.01 gap against the daily records. The rule requires the rounded daily accruals to sum to the total, so the recorded daily amounts win. ACC-002: 4 + 4 = 8 mils = BHD 0.008. |
| Accrual base for Day 6 | closing balance before the same day's capitalisation = AED 440.00 / BHD 10.000 | `accrueDailyInterest()` | Using the post-capitalisation balance would make Day 6 interest depend on its own credit (circular). Here the rounded Day 6 result would be the same (0.176 -> 0.18 either way), but the non-circular definition is the one I can defend without checking coincidence. |
| Fee currency for a BHD overdraft | nominal 25 units in the account's currency: 25.000 BHD = 25000 mils if it ever fires | `feeMinor = 25 * currency.minorPerUnit()` | The brief only names AED 25.00. I apply the same nominal tariff per account currency rather than inventing an FX rate. ACC-002 never closes negative, so no BHD fee exists in this replay. |
| Fee ordering at a close | fee first, then interest accrual on the post-fee closing balance | `replay()` loop | The fee is part of the day's closing ledger before interest is measured. On Day 5 the balance is negative both before (-155.00) and after (-180.00), so the accrual is 0.00 either way; on Day 6 the -25.00 fee is already in the 440.00 base. |
| Approval threshold | available after new hold >= 0.00 | `applyAuthorization()` | Exact boundary from "at or above zero". Auth-A clears it with +50.00; Auth-B misses by 245.00. No tolerance and no buffer; if a hold landed exactly on zero it would be approved. |
| Settlement tolerance | settlement amount must be <= the active hold; any unused hold is released in full | `applySettlement()` | Auth-A's 185.00 is under the 200.00 hold. A settlement above the hold is rejected with `SETTLEMENT_EXCEEDS_HOLD`; nothing in the stream triggers that, but silently letting it through would create unfunded exposure beyond the authorized amount. |
| Reversal amount | exactly -1 x the target's net posted amount: +620.00 | `applyReversal()` | E7 posted -620.00; E9 posts +620.00 with `value_date` Day 2. At most one reversal per target. It does not reverse the later 25.00 fee or prior accruals. |
| Stream ordering | sort by posting day, then original stream index; E10 is processed on Day 5 after E8 | `replay()` | The prompt lists E10 after E9 but labels E10 Day 5. Bucketing by posted day lets Day 5 close see E10; list position would have made it arrive after Day 6. E9 is Day 6. The two touch different accounts so ACC-001 numbers are identical either way; ACC-002 needs E10 on Day 5 to earn its two 0.004 accruals. |

## 3. Resulting numbers worth memorising for the defence

### Daily close, after fees, before interest capitalisation

| Day | ACC-001 closing | ACC-001 available | Active holds | ACC-002 closing | ACC-001 accrual | ACC-002 accrual |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | AED 250.00 | AED 250.00 | AED 0.00 | BHD 0.000 | AED 0.10 | BHD 0.000 |
| 2 | AED 250.00 | AED 50.00 | AED 200.00 | BHD 0.000 | AED 0.10 | BHD 0.000 |
| 3 | AED 650.00 | AED 450.00 | AED 200.00 | BHD 0.000 | AED 0.26 | BHD 0.000 |
| 4 | AED 465.00 | AED 465.00 | AED 0.00 | BHD 0.000 | AED 0.19 | BHD 0.000 |
| 5 | AED -180.00 | AED -180.00 | AED 0.00 | BHD 10.000 | AED 0.00 | BHD 0.004 |
| 6 (pre-capitalisation) | AED 440.00 | AED 440.00 | AED 0.00 | BHD 10.000 | AED 0.18 | BHD 0.004 |
| 6 (final, after capitalisation) | **AED 440.83** | **AED 440.83** | AED 0.00 | **BHD 10.008** | | |

### Memorised derivations

- Day 1: 1,200.00 - 950.00 = **250.00**.
- Day 2: Auth-A hold 200.00 leaves 250.00 - 200.00 = **50.00 available**; ledger unchanged at 250.00.
- Day 3: 250.00 + 400.00 = **650.00**; available 650.00 - 200.00 = 450.00.
- Day 4: 650.00 - 185.00 = **465.00**; hold 200.00 released. E6 rejected; 465.00 - 180.00 = 285.00 is the counterfactual if E6 were wrongly accepted.
- Day 5: Day 4's 465.00 minus E7's 620.00 = **-155.00**. Auth-B would leave -155.00 - 90.00 = **-245.00**, so declined. Fee: -155.00 - 25.00 = **-180.00**. ACC-002: 3.334 + 3.333 + 3.333 = **10.000**.
- Day 6: -180.00 + 620.00 = **440.00** before interest. Fee not repeated. Accrual 440.00 x 0.0004 = 0.176 -> **0.18**. Capitalised ACC-001 total: 0.10 + 0.10 + 0.26 + 0.19 + 0.00 + 0.18 = **0.83**. Final: 440.00 + 0.83 = **440.83**. ACC-002: 0.004 + 0.004 = **0.008**; final 10.000 + 0.008 = **10.008**.
- Day 2 restated at end of Day 5, before fees: 250.00 - 620.00 = **-370.00**.
- Day 2 restated at end of Day 6, after E9: 250.00 - 620.00 + 620.00 = **250.00**.
- Fees: **one**, AED 25.00 on Day 5. Interest capitalised: AED 0.83 and BHD 0.008. Final balances: ACC-001 AED 440.83, ACC-002 BHD 10.008.

### Numbers that could have been but are not

- **AED 0.82** for ACC-001: single rounding of unrounded total 0.822; rejected by criterion 8 because it breaks the sum of rounded daily accruals by 0.01.
- **AED 0.00 for Day 5 accrual**: our actual path-dependent answer. A restated view would give Day 5 AED 0.18 and total AED 1.01; kept as the deliberate failing test.
- **BHD 10.002 or BHD 9.999**: three instalments of 3.334 or 3.333; rejected because neither equals the 10.000 credit.
- **AED 285.00 on Day 4**: what E6 would have produced if an unknown-auth settlement were allowed. Actual is 465.00.
- **AED -395.00 on Day 2**: what you would get if a 25.00 fee were retroactively booked with value_date Day 2. Not our model; our one fee has value_date Day 5, so the Day 2 restatement stays -370.00.
- **AED 440.00 available at Day 6 if the interest credit were excluded**: available includes all booked entries, including the capitalised interest, so final available is 440.83. The 440.00 is the closing balance *before* capitalisation, used as the Day 6 accrual base.
