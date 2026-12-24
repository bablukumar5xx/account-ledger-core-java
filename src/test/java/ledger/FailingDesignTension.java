package ledger;

/**
 * ONE DELIBERATELY FAILING TEST against the current design.
 *
 * Run with: ./failing-test.sh
 *
 * It is a separate class (not part of LedgerTestSuite), so the normal suite
 * stays green. The failure is the point: it keeps a real limitation of the
 * chosen accrual model visible.
 */
public final class FailingDesignTension {
    private FailingDesignTension() {
    }

    public static void main(String[] args) {
        LedgerEngine engine =
                new LedgerEngine(EventStream.accounts(), EventStream.events()).replay();

        // ------------------------------------------------------------------
        // THIS TEST FAILS ON PURPOSE AGAINST THE CURRENT DESIGN.
        //
        // Actual:   engine.accrualFor("ACC-001", 5).accrual == AED 0.00
        // Expected: AED 0.18 (the alternative, restatement-based reading)
        //
        // What it reveals:
        // Daily accruals are recorded at each day's close and never
        // restated. At the close of Day 5, E9 has not arrived. The value-date
        // closing balance is -155.00, then -180.00 after the fee, so no
        // interest accrues for Day 5.
        //
        // E9 arrives on Day 6 with value_date Day 2 and adds AED 620.00.
        // Looking back from the end of Day 6 at every entry with
        // value_date <= Day 5 (the fee is included because fees are not
        // reversed) gives 465.00 - 25.00 = 440.00. At 0.04% per day,
        // 440.00 * 0.0004 = 0.176, rounded half-up to 0.18. Under that
        // restated view Day 5 should accrue AED 0.18, not AED 0.00.
        //
        // If Day 5 were restated, ACC-001's capitalised interest would be
        // 0.10 + 0.10 + 0.26 + 0.19 + 0.18 + 0.18 = AED 1.01 instead of
        // AED 0.83. The fee itself would also have to be revisited, because
        // a purely value-date view no longer sees a negative Day 5 close.
        //
        // I keep path-dependent accruals: closed days are not reopened for
        // interest. Restating would require a separate policy for clawing
        // back fees and accruals already reported. This failing test is the
        // price of that choice; it stays visible on purpose.
        // ------------------------------------------------------------------
        Money actual = engine.accrualFor("ACC-001", 5).accrual;
        Money expected = Money.parse("0.18", Currency.AED);
        if (!expected.equals(actual)) {
            throw new AssertionError(
                    "restating Day 5 after E9 should accrue AED 0.18, but the engine reports "
                            + actual + " (Day 5 closed negative before E9 was posted)");
        }
        System.out.println("UNEXPECTED PASS: Day 5 accrual was " + actual);
    }
}
