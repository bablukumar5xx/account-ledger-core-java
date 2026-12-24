package ledger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The fixed six-day event stream, written out once and never edited.
 *
 * E10 is listed after E9 in the prompt but carries Day 5. The engine buckets
 * events by their posting day and keeps stream order inside a day, so E10 is
 * processed on Day 5 (its own day) and E9 on Day 6. The two touch different
 * accounts, so the flip changes no ACC-001 result; for ACC-002 it lets the
 * Day 5 close see the BHD 10.000 credit.
 */
public final class EventStream {
    private EventStream() {
    }

    public static List<Account> accounts() {
        return new ArrayList<Account>(Arrays.asList(
                new Account("ACC-001", Currency.AED, Money.zero(Currency.AED)),
                new Account("ACC-002", Currency.BHD, Money.zero(Currency.BHD))));
    }

    public static List<Event> events() {
        List<Event> rows = new ArrayList<Event>();
        rows.add(new Event("E1", 1, 1, Event.CREDIT, 1, "ACC-001",
                Money.parse("1,200.00", Currency.AED), null, null, 1, "opening credit"));
        rows.add(new Event("E2", 2, 1, Event.DEBIT, 1, "ACC-001",
                Money.parse("950.00", Currency.AED), null, null, 1, ""));
        rows.add(new Event("E3", 3, 2, Event.AUTHORIZATION, 2, "ACC-001",
                Money.parse("200.00", Currency.AED), "Auth-A", null, 1, ""));
        rows.add(new Event("E4", 4, 3, Event.CREDIT, 3, "ACC-001",
                Money.parse("400.00", Currency.AED), null, null, 1, ""));
        rows.add(new Event("E5", 5, 4, Event.SETTLEMENT, 4, "ACC-001",
                Money.parse("185.00", Currency.AED), "Auth-A", null, 1, ""));
        rows.add(new Event("E6", 6, 4, Event.SETTLEMENT, 4, "ACC-001",
                Money.parse("180.00", Currency.AED), "Auth-Z", null, 1,
                "Auth-Z has no preceding authorization event"));
        rows.add(new Event("E7", 7, 5, Event.DEBIT, 2, "ACC-001",
                Money.parse("620.00", Currency.AED), null, null, 1, "backdated debit"));
        rows.add(new Event("E8", 8, 5, Event.AUTHORIZATION, 5, "ACC-001",
                Money.parse("90.00", Currency.AED), "Auth-B", null, 1, ""));
        rows.add(new Event("E9", 9, 6, Event.REVERSAL, 2, "ACC-001",
                null, null, "E7", 1, "reverses E7"));
        rows.add(new Event("E10", 10, 5, Event.CREDIT, 5, "ACC-002",
                Money.parse("10.000", Currency.BHD), null, null, 3,
                "three instalments, value_date Day 5"));
        return rows;
    }
}
