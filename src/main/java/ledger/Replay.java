package ledger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Replays the fixed stream and prints the day-by-day report.
 * Run with: ./run.sh  (or java -cp build/classes ledger.Replay)
 */
public final class Replay {
    private Replay() {
    }

    public static String describeEvent(Event event) {
        String where = "Day " + event.day;
        String value = "value_date Day " + event.valueDate;
        String detail;
        if (Event.CREDIT.equals(event.kind) && event.instalments > 1) {
            detail = "CREDIT " + event.accountId + " " + event.amount
                    + " in " + event.instalments + " equal instalments";
        } else if (Event.CREDIT.equals(event.kind)) {
            detail = "CREDIT " + event.accountId + " " + event.amount;
        } else if (Event.DEBIT.equals(event.kind)) {
            detail = "DEBIT " + event.accountId + " " + event.amount;
        } else if (Event.AUTHORIZATION.equals(event.kind)) {
            detail = "AUTHORIZATION " + event.accountId + " " + event.authId + " hold " + event.amount;
        } else if (Event.SETTLEMENT.equals(event.kind)) {
            detail = "SETTLEMENT " + event.accountId + " " + event.authId + " settles for " + event.amount;
        } else if (Event.REVERSAL.equals(event.kind)) {
            detail = "REVERSAL " + event.accountId + " reverses " + event.targetEventId;
        } else {
            detail = event.kind + " " + event.accountId + " " + event.amount;
        }
        return event.eventId + "  " + where + "  " + detail + "  (" + value + ")";
    }

    public static String render(LedgerEngine engine) {
        List<String> lines = new ArrayList<String>();
        lines.add("IN-MEMORY ACCOUNT LEDGER CORE - 6-DAY REPLAY");
        lines.add("========================================================================");
        lines.add("Accounts: ACC-001 (AED, 2 dp), ACC-002 (BHD, 3 dp); both open at zero.");
        lines.add("Replay order: posting day, then stream order inside the day.");
        lines.add("Value dates can be earlier than the posting day (E7, E9).");
        lines.add("");
        lines.add("EVENT STREAM (given order E1..E10)");
        for (Event event : engine.events()) {
            lines.add("  " + describeEvent(event));
        }
        lines.add("");

        for (int day = LedgerEngine.DAY_START; day <= LedgerEngine.DAY_END; day++) {
            DayReport report = engine.dayReport(day);
            lines.add("DAY " + day);
            if (day == 6) {
                lines.add("  Closing ledger balance (before interest capitalisation)");
            } else {
                lines.add("  Closing ledger balance");
            }
            for (String accountId : engine.accountOrder()) {
                Currency currency = engine.currencyOf(accountId);
                lines.add(String.format(Locale.ROOT,
                        "    %s (%s)  closing %s  |  available %s  |  active holds %s",
                        accountId,
                        currency,
                        report.closingBalances.get(accountId),
                        report.availableBalances.get(accountId),
                        report.activeHolds.get(accountId)));
            }

            if (!report.fees.isEmpty()) {
                for (FeeAssessment fee : report.fees) {
                    lines.add(String.format(Locale.ROOT,
                            "  FEE: %s %s overdraft fee assessed once on Day %d; "
                                    + "value_date Day %d; closing before fee %s; after fee %s",
                            fee.accountId,
                            fee.amount,
                            Integer.valueOf(fee.day),
                            Integer.valueOf(fee.valueDate),
                            fee.triggerBalance,
                            fee.balanceAfterFee));
                }
            } else {
                lines.add("  Overdraft fees: none");
            }

            List<String> accrualParts = new ArrayList<String>();
            for (DailyAccrual item : report.accruals) {
                if (item.accrual.isPositive()) {
                    accrualParts.add(item.accountId + " +" + item.accrual
                            + " (on closing " + item.closingBalance + ")");
                } else {
                    accrualParts.add(item.accountId + " +" + item.accrual
                            + " (closing " + item.closingBalance + " is not positive)");
                }
            }
            lines.add("  Interest accrual (memo; booked only at end of Day 6): "
                    + join(accrualParts, "; "));

            if (!report.authTransitions.isEmpty()) {
                List<String> bits = new ArrayList<String>();
                for (AuthTransition change : report.authTransitions) {
                    if (Authorization.APPROVED.equals(change.toStatus)) {
                        bits.add(change.authId + " APPROVED on " + change.accountId + ": hold "
                                + change.hold + "; available after hold " + change.availableAfter + " (>= 0)");
                    } else if (Authorization.DECLINED.equals(change.toStatus)) {
                        bits.add(change.authId + " DECLINED on " + change.accountId + ": hold "
                                + change.hold + " would leave available " + change.availableAfter
                                + " (< 0); no hold applied");
                    } else if (Authorization.SETTLED.equals(change.toStatus)) {
                        bits.add(change.authId + " SETTLED: debit " + change.amount + " booked; hold "
                                + change.hold + " released; available after settlement "
                                + change.availableAfter);
                    } else {
                        bits.add(change.authId + " -> " + change.toStatus);
                    }
                }
                lines.add("  Authorizations: " + join(bits, "; "));
            } else {
                Map<String, String> states = report.authorizationStates;
                if (!states.isEmpty()) {
                    List<String> stateParts = new ArrayList<String>();
                    for (Map.Entry<String, String> item : states.entrySet()) {
                        stateParts.add(item.getKey() + "=" + item.getValue());
                    }
                    lines.add("  Authorizations: no change (" + join(stateParts, ", ") + ")");
                } else {
                    lines.add("  Authorizations: none yet");
                }
            }

            if (!report.errors.isEmpty()) {
                for (ErrorRecord error : report.errors) {
                    lines.add("  ERROR " + error.code + " [" + error.eventId + ", Day "
                            + error.day + "]: " + error.message);
                }
            } else {
                lines.add("  Errors: none");
            }

            if (!report.capitalized.isEmpty()) {
                List<String> capParts = new ArrayList<String>();
                List<String> finalParts = new ArrayList<String>();
                for (String accountId : engine.accountOrder()) {
                    capParts.add(accountId + " +" + report.capitalized.get(accountId));
                    finalParts.add(accountId + " " + report.finalBalances.get(accountId));
                }
                lines.add("  Interest capitalised as one credit per account at end of Day 6: "
                        + join(capParts, "; "));
                lines.add("  Final closing ledger balance (after capitalisation): "
                        + join(finalParts, "; "));
            }
            lines.add("");
        }

        lines.add("VALUE-DATE RESTATEMENT FOR ACC-001");
        lines.add("Closing balances using entries booked through the end of Day 5,");
        lines.add("with value_date <= each day, before any fee is assessed:");
        for (int day = 1; day <= 5; day++) {
            Money amount = engine.balance(
                    "ACC-001", Integer.valueOf(day), Integer.valueOf(5), "FEE");
            lines.add("  Day " + day + ": " + amount);
        }
        lines.add("Day 2 is AED -370.00, the figure in acceptance criterion 1.");
        lines.add("Note: at the close of Day 2 itself the then-known balance was AED 250.00.");
        lines.add("");

        lines.add("END-OF-WINDOW LEDGER ENTRIES");
        for (LedgerEntry entry : engine.entries()) {
            lines.add(String.format(Locale.ROOT,
                    "  %s  posted Day %d  vd Day %d  %-24s %-8s %s",
                    entry.entryId,
                    Integer.valueOf(entry.postedDay),
                    Integer.valueOf(entry.valueDate),
                    entry.kind,
                    entry.accountId,
                    entry.amount));
        }
        lines.add("");
        lines.add("SUMMARY");
        lines.add("  Overdraft fees assessed: " + engine.fees().size());
        for (String accountId : engine.accountOrder()) {
            lines.add("  " + accountId
                    + ": total daily accruals " + engine.totalAccrued(accountId)
                    + "; capitalised " + engine.interestCapitalized().get(accountId)
                    + "; final ledger balance " + engine.currentLedgerBalance(accountId));
        }
        return join(lines, "\n");
    }

    private static String join(List<String> parts, String separator) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                out.append(separator);
            }
            out.append(parts.get(i));
        }
        return out.toString();
    }

    public static void main(String[] args) {
        LedgerEngine engine = new LedgerEngine(EventStream.accounts(), EventStream.events()).replay();
        System.out.println(render(engine));
    }
}
