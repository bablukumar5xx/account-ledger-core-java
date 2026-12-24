package ledger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic, single-threaded replay engine for the six-day ledger.
 *
 * Replay runs once in posting-day order (Day 1..6), with stream order inside
 * a day. The entry log is append-only; balances are always derived from it.
 */
public final class LedgerEngine {
    public static final int DAY_START = 1;
    public static final int DAY_END = 6;

    /** AED 25.00 nominal tariff, applied in the account's own currency. */
    public static final int OVERDRAFT_FEE_MAJOR = 25;

    /** 0.04% per day = 4 / 10,000 = 1 / 2,500. */
    public static final int DAILY_INTEREST_NUMERATOR = 4;
    public static final long DAILY_INTEREST_DENOMINATOR = 10_000L;

    public static final String KIND_CREDIT = "CREDIT";
    public static final String KIND_DEBIT = "DEBIT";
    public static final String KIND_INSTALMENT = "INSTALMENT";
    public static final String KIND_SETTLEMENT_DEBIT = "SETTLEMENT_DEBIT";
    public static final String KIND_REVERSAL = "REVERSAL";
    public static final String KIND_FEE = "FEE";
    public static final String KIND_INTEREST = "INTEREST_CAPITALISATION";

    private final Map<String, Account> accounts = new LinkedHashMap<String, Account>();
    private final List<String> accountOrder = new ArrayList<String>();
    private final List<Event> events;
    private final Map<String, Event> eventsById = new LinkedHashMap<String, Event>();

    private final List<LedgerEntry> entries = new ArrayList<LedgerEntry>();
    private int entrySeq = 0;

    private final Map<String, Authorization> authorizations = new LinkedHashMap<String, Authorization>();
    private final List<AuthTransition> authTransitions = new ArrayList<AuthTransition>();
    private final List<FeeAssessment> fees = new ArrayList<FeeAssessment>();
    private final List<ErrorRecord> errors = new ArrayList<ErrorRecord>();
    private final List<DailyAccrual> accruals = new ArrayList<DailyAccrual>();
    private final Map<Integer, DayReport> dayReports = new LinkedHashMap<Integer, DayReport>();
    private final Map<String, Money> interestCapitalized = new LinkedHashMap<String, Money>();
    private final Map<String, LedgerEntry> interestEntries = new LinkedHashMap<String, LedgerEntry>();

    private final Set<String> feeKeys = new HashSet<String>();
    private final Set<String> reversedTargets = new HashSet<String>();
    private boolean hasRun = false;

    public LedgerEngine(List<Account> accountList, List<Event> eventList) {
        if (accountList == null || eventList == null) {
            throw new IllegalArgumentException("accounts and events are required");
        }
        for (Account account : accountList) {
            if (account == null) {
                throw new IllegalArgumentException("null account");
            }
            if (accounts.containsKey(account.accountId)) {
                throw new IllegalArgumentException("duplicate account: " + account.accountId);
            }
            if (account.openingBalance == null || account.openingBalance.minor() != 0L) {
                throw new IllegalArgumentException("this exercise starts every account at zero");
            }
            if (account.openingBalance.currency() != account.currency) {
                throw new IllegalArgumentException("opening balance currency mismatch");
            }
            accounts.put(account.accountId, account);
            accountOrder.add(account.accountId);
        }

        this.events = new ArrayList<Event>(eventList);
        Set<Integer> seenIndexes = new HashSet<Integer>();
        for (Event event : this.events) {
            if (event == null) {
                throw new IllegalArgumentException("null event");
            }
            if (eventsById.containsKey(event.eventId)) {
                throw new IllegalArgumentException("duplicate event id: " + event.eventId);
            }
            if (seenIndexes.contains(Integer.valueOf(event.streamIndex))) {
                throw new IllegalArgumentException("duplicate stream index: " + event.streamIndex);
            }
            seenIndexes.add(Integer.valueOf(event.streamIndex));
            eventsById.put(event.eventId, event);
        }
    }

    // ------------------------------------------------------------------ read API

    public List<Account> accounts() {
        List<Account> out = new ArrayList<Account>();
        for (String id : accountOrder) {
            out.add(accounts.get(id));
        }
        return Collections.unmodifiableList(out);
    }

    public List<String> accountOrder() {
        return Collections.unmodifiableList(new ArrayList<String>(accountOrder));
    }

    public List<Event> events() {
        return Collections.unmodifiableList(new ArrayList<Event>(events));
    }

    public List<LedgerEntry> entries() {
        return Collections.unmodifiableList(new ArrayList<LedgerEntry>(entries));
    }

    public List<LedgerEntry> entriesForEvent(String eventId) {
        List<LedgerEntry> out = new ArrayList<LedgerEntry>();
        for (LedgerEntry entry : entries) {
            if (entry.source.equals(eventId)) {
                out.add(entry);
            }
        }
        return Collections.unmodifiableList(out);
    }

    public Map<String, Authorization> authorizations() {
        return Collections.unmodifiableMap(new LinkedHashMap<String, Authorization>(authorizations));
    }

    public Authorization authorization(String authId) {
        return authorizations.get(authId);
    }

    public Map<String, String> authorizationStates() {
        Map<String, String> states = new LinkedHashMap<String, String>();
        for (Map.Entry<String, Authorization> item : authorizations.entrySet()) {
            states.put(item.getKey(), item.getValue().status());
        }
        return states;
    }

    public List<AuthTransition> authTransitions() {
        return Collections.unmodifiableList(new ArrayList<AuthTransition>(authTransitions));
    }

    public List<FeeAssessment> fees() {
        return Collections.unmodifiableList(new ArrayList<FeeAssessment>(fees));
    }

    public List<ErrorRecord> errors() {
        return Collections.unmodifiableList(new ArrayList<ErrorRecord>(errors));
    }

    public List<DailyAccrual> accruals() {
        return Collections.unmodifiableList(new ArrayList<DailyAccrual>(accruals));
    }

    public DayReport dayReport(int day) {
        DayReport report = dayReports.get(Integer.valueOf(day));
        if (report == null) {
            throw new IllegalArgumentException("no report for Day " + day);
        }
        return report;
    }

    public Map<String, Money> interestCapitalized() {
        return Collections.unmodifiableMap(new LinkedHashMap<String, Money>(interestCapitalized));
    }

    public Map<String, LedgerEntry> interestEntries() {
        return Collections.unmodifiableMap(new LinkedHashMap<String, LedgerEntry>(interestEntries));
    }

    public Currency currencyOf(String accountId) {
        return requireAccount(accountId).currency;
    }

    /**
     * Sum booked entries for an account. valueDate, postedThrough and
     * excludeKinds are optional filters (null / empty means no filter).
     */
    public Money balance(String accountId, Integer valueDate, Integer postedThrough, String... excludeKinds) {
        Account account = requireAccount(accountId);
        Set<String> excluded = excludeKinds == null || excludeKinds.length == 0
                ? Collections.<String>emptySet()
                : new HashSet<String>(Arrays.asList(excludeKinds));
        long total = 0L;
        for (LedgerEntry entry : entries) {
            if (!entry.accountId.equals(accountId)) {
                continue;
            }
            if (excluded.contains(entry.kind)) {
                continue;
            }
            if (valueDate != null && entry.valueDate > valueDate.intValue()) {
                continue;
            }
            if (postedThrough != null && entry.postedDay > postedThrough.intValue()) {
                continue;
            }
            total += entry.amount.minor();
        }
        return Money.of(total, account.currency);
    }

    public Money balance(String accountId) {
        return balance(accountId, null, null);
    }

    public Money closingBalance(int day, String accountId, Integer postedThrough) {
        return balance(accountId, Integer.valueOf(day), postedThrough);
    }

    public Money currentLedgerBalance(String accountId) {
        return balance(accountId, null, null);
    }

    public Money activeHoldsTotal(String accountId) {
        Currency currency = requireAccount(accountId).currency;
        long total = 0L;
        for (Authorization auth : authorizations.values()) {
            if (auth.accountId.equals(accountId) && Authorization.APPROVED.equals(auth.status())) {
                total += auth.hold.minor();
            }
        }
        return Money.of(total, currency);
    }

    public Money availableBalance(String accountId) {
        Currency currency = requireAccount(accountId).currency;
        return Money.of(
                currentLedgerBalance(accountId).minor() - activeHoldsTotal(accountId).minor(),
                currency);
    }

    public DailyAccrual accrualFor(String accountId, int day) {
        for (DailyAccrual item : accruals) {
            if (item.accountId.equals(accountId) && item.day == day) {
                return item;
            }
        }
        throw new IllegalArgumentException("no accrual for " + accountId + " on Day " + day);
    }

    public Money totalAccrued(String accountId) {
        Currency currency = requireAccount(accountId).currency;
        long total = 0L;
        for (DailyAccrual item : accruals) {
            if (item.accountId.equals(accountId)) {
                total += item.accrual.minor();
            }
        }
        return Money.of(total, currency);
    }

    // ------------------------------------------------------------------ replay

    public LedgerEngine replay() {
        if (hasRun) {
            throw new IllegalStateException("replay() may only be called once");
        }
        Map<Integer, List<Event>> byDay = new LinkedHashMap<Integer, List<Event>>();
        for (int day = DAY_START; day <= DAY_END; day++) {
            byDay.put(Integer.valueOf(day), new ArrayList<Event>());
        }
        for (Event event : events) {
            List<Event> bucket = byDay.get(Integer.valueOf(event.day));
            if (bucket == null) {
                throw new IllegalArgumentException(
                        "event outside the six-day window: " + event.eventId + " on Day " + event.day);
            }
            bucket.add(event);
        }

        for (int day = DAY_START; day <= DAY_END; day++) {
            int feesBefore = fees.size();
            int accrualsBefore = accruals.size();
            int transitionsBefore = authTransitions.size();
            int errorsBefore = errors.size();

            List<Event> bucket = byDay.get(Integer.valueOf(day));
            Collections.sort(bucket, new Comparator<Event>() {
                @Override
                public int compare(Event left, Event right) {
                    return Integer.compare(left.streamIndex, right.streamIndex);
                }
            });
            for (Event event : bucket) {
                applyEvent(event);
            }

            for (String accountId : accountOrder) {
                assessOverdraftFee(accountId, day);
            }
            for (String accountId : accountOrder) {
                accrueDailyInterest(accountId, day);
            }

            Map<String, Money> closing = new LinkedHashMap<String, Money>();
            Map<String, Money> available = new LinkedHashMap<String, Money>();
            Map<String, Money> holds = new LinkedHashMap<String, Money>();
            for (String accountId : accountOrder) {
                closing.put(accountId, currentLedgerBalance(accountId));
                available.put(accountId, availableBalance(accountId));
                holds.put(accountId, activeHoldsTotal(accountId));
            }
            Map<String, Money> finalCopy = new LinkedHashMap<String, Money>(closing);
            DayReport report = new DayReport(
                    day,
                    Collections.unmodifiableMap(closing),
                    Collections.unmodifiableMap(available),
                    Collections.unmodifiableMap(holds),
                    Collections.unmodifiableMap(authorizationStates()),
                    Collections.unmodifiableList(new ArrayList<FeeAssessment>(fees.subList(feesBefore, fees.size()))),
                    Collections.unmodifiableList(new ArrayList<DailyAccrual>(accruals.subList(accrualsBefore, accruals.size()))),
                    Collections.unmodifiableList(new ArrayList<AuthTransition>(authTransitions.subList(transitionsBefore, authTransitions.size()))),
                    Collections.unmodifiableList(new ArrayList<ErrorRecord>(errors.subList(errorsBefore, errors.size()))),
                    finalCopy,
                    new LinkedHashMap<String, Money>());
            dayReports.put(Integer.valueOf(day), report);
        }

        // Daily accruals are memorandum entries until they capitalise as one
        // credit per account at the end of Day 6. The credit is the exact sum
        // of the already-rounded daily accruals: no second rounding, no discard.
        for (String accountId : accountOrder) {
            Currency currency = accounts.get(accountId).currency;
            long totalMinor = 0L;
            for (DailyAccrual item : accruals) {
                if (item.accountId.equals(accountId)) {
                    totalMinor += item.accrual.minor();
                }
            }
            interestCapitalized.put(accountId, Money.of(totalMinor, currency));
        }
        for (String accountId : accountOrder) {
            Money amount = interestCapitalized.get(accountId);
            if (amount.minor() == 0L) {
                continue;
            }
            LedgerEntry entry = appendEntry(
                    "INTEREST:" + accountId,
                    KIND_INTEREST,
                    accountId,
                    DAY_END,
                    DAY_END,
                    amount,
                    "capitalised sum of rounded daily accruals, Days 1-6");
            interestEntries.put(accountId, entry);
        }

        DayReport finalReport = dayReports.get(Integer.valueOf(DAY_END));
        finalReport.capitalized.putAll(interestCapitalized);
        finalReport.finalBalances.clear();
        for (String accountId : accountOrder) {
            finalReport.finalBalances.put(accountId, currentLedgerBalance(accountId));
        }
        hasRun = true;
        return this;
    }

    // ------------------------------------------------------------------ events

    private void applyEvent(Event event) {
        String kind = event.kind == null ? "" : event.kind;
        if (Event.CREDIT.equals(kind)) {
            applyCredit(event);
        } else if (Event.DEBIT.equals(kind)) {
            applyDebit(event);
        } else if (Event.AUTHORIZATION.equals(kind)) {
            applyAuthorization(event);
        } else if (Event.SETTLEMENT.equals(kind)) {
            applySettlement(event);
        } else if (Event.REVERSAL.equals(kind)) {
            applyReversal(event);
        } else {
            recordError(event.day, event.eventId, "UNKNOWN_EVENT_KIND", "unknown kind " + event.kind);
        }
    }

    private void applyCredit(Event event) {
        Account account = requireAccount(event.accountId);
        if (event.amount == null || event.amount.minor() <= 0L) {
            recordError(event.day, event.eventId, "INVALID_AMOUNT", "credit needs a positive amount");
            return;
        }
        checkCurrency(account, event);
        if (event.instalments > 1) {
            long[] parts = splitInstalments(event.amount.minor(), event.instalments);
            for (int index = 0; index < parts.length; index++) {
                appendEntry(
                        event.eventId,
                        KIND_INSTALMENT,
                        event.accountId,
                        event.day,
                        event.valueDate,
                        Money.of(parts[index], account.currency),
                        String.format(Locale.ROOT, "instalment %d/%d of %s",
                                Integer.valueOf(index + 1), Integer.valueOf(event.instalments), event.eventId));
            }
        } else {
            appendEntry(
                    event.eventId,
                    KIND_CREDIT,
                    event.accountId,
                    event.day,
                    event.valueDate,
                    event.amount,
                    event.note);
        }
    }

    private void applyDebit(Event event) {
        Account account = requireAccount(event.accountId);
        if (event.amount == null || event.amount.minor() <= 0L) {
            recordError(event.day, event.eventId, "INVALID_AMOUNT", "debit needs a positive amount");
            return;
        }
        checkCurrency(account, event);
        // Debits are not blocked for insufficient funds; overdraft is priced
        // by the end-of-day fee rule instead.
        appendEntry(
                event.eventId,
                KIND_DEBIT,
                event.accountId,
                event.day,
                event.valueDate,
                event.amount.negate(),
                event.note);
    }

    private void applyAuthorization(Event event) {
        Account account = requireAccount(event.accountId);
        if (event.authId == null || event.authId.isEmpty() || event.amount == null || event.amount.minor() <= 0L) {
            recordError(event.day, event.eventId, "INVALID_AUTHORIZATION",
                    "authorization needs auth_id and a positive hold");
            return;
        }
        checkCurrency(account, event);
        if (authorizations.containsKey(event.authId)) {
            recordError(event.day, event.eventId, "DUPLICATE_AUTHORIZATION",
                    "authorization " + event.authId + " already exists");
            return;
        }

        Money ledger = currentLedgerBalance(event.accountId);
        Money holds = activeHoldsTotal(event.accountId);
        Money availableAfter = ledger.minus(holds).minus(event.amount);
        String status;
        String reason;
        if (!availableAfter.isNegative()) {
            status = Authorization.APPROVED;
            reason = "";
        } else {
            status = Authorization.DECLINED;
            reason = "AVAILABLE_BELOW_ZERO";
        }

        Authorization auth = new Authorization(
                event.authId,
                event.accountId,
                event.amount,
                event.day,
                status,
                availableAfter);
        authorizations.put(event.authId, auth);
        authTransitions.add(new AuthTransition(
                event.day,
                event.authId,
                event.accountId,
                null,
                status,
                event.amount,
                availableAfter,
                null,
                event.eventId,
                reason));
    }

    private void applySettlement(Event event) {
        Account account = requireAccount(event.accountId);
        if (event.authId == null || event.amount == null || event.amount.minor() <= 0L) {
            recordError(event.day, event.eventId, "INVALID_SETTLEMENT",
                    "settlement needs auth_id and a positive amount");
            return;
        }
        checkCurrency(account, event);

        Authorization auth = authorizations.get(event.authId);
        if (auth == null) {
            recordError(event.day, event.eventId, "UNKNOWN_AUTHORIZATION",
                    "settlement references " + event.authId
                            + ", which has no authorization in the ledger; rejected and no funds moved");
            return;
        }
        if (!Authorization.APPROVED.equals(auth.status())) {
            recordError(event.day, event.eventId, "AUTH_NOT_ACTIVE",
                    "authorization " + event.authId + " is " + auth.status()
                            + ", not active; rejected and no funds moved");
            return;
        }
        if (!auth.accountId.equals(event.accountId)) {
            recordError(event.day, event.eventId, "AUTH_ACCOUNT_MISMATCH",
                    "authorization " + event.authId + " belongs to " + auth.accountId);
            return;
        }
        if (event.amount.compareTo(auth.hold) > 0) {
            recordError(event.day, event.eventId, "SETTLEMENT_EXCEEDS_HOLD",
                    "settlement " + event.amount + " exceeds hold " + auth.hold + " for " + event.authId);
            return;
        }

        appendEntry(
                event.eventId,
                KIND_SETTLEMENT_DEBIT,
                event.accountId,
                event.day,
                event.valueDate,
                event.amount.negate(),
                "settlement of " + event.authId);
        String previous = auth.status();
        auth.markSettled(event.amount, event.day);
        authTransitions.add(new AuthTransition(
                event.day,
                event.authId,
                event.accountId,
                previous,
                Authorization.SETTLED,
                auth.hold,
                availableBalance(event.accountId),
                event.amount,
                event.eventId,
                "hold released in full; actual settlement booked"));
    }

    private void applyReversal(Event event) {
        Event target = event.targetEventId == null ? null : eventsById.get(event.targetEventId);
        if (target == null) {
            recordError(event.day, event.eventId, "UNKNOWN_REVERSAL_TARGET",
                    "reversal target " + event.targetEventId + " is not in the event log");
            return;
        }
        if (reversedTargets.contains(target.eventId)) {
            recordError(event.day, event.eventId, "ALREADY_REVERSED",
                    "event " + target.eventId + " has already been reversed");
            return;
        }
        List<LedgerEntry> targetEntries = entriesForEvent(target.eventId);
        if (targetEntries.isEmpty()) {
            recordError(event.day, event.eventId, "NOTHING_TO_REVERSE",
                    "event " + target.eventId + " produced no ledger entries");
            return;
        }

        String accountId = target.accountId != null ? target.accountId : event.accountId;
        if (event.accountId != null && !event.accountId.equals(accountId)) {
            recordError(event.day, event.eventId, "REVERSAL_ACCOUNT_MISMATCH",
                    "reversal account does not match target");
            return;
        }
        Account account = requireAccount(accountId);
        long netMinor = 0L;
        for (LedgerEntry entry : targetEntries) {
            netMinor += entry.amount.minor();
        }
        if (netMinor == 0L) {
            recordError(event.day, event.eventId, "NOTHING_TO_REVERSE", "target event nets to zero");
            return;
        }

        // A reversal appends the opposite net entry. The target's entries stay
        // exactly where they were. Only the target's own entries are reversed;
        // downstream consequences (for example a later fee) are not.
        appendEntry(
                event.eventId,
                KIND_REVERSAL,
                accountId,
                event.day,
                event.valueDate,
                Money.of(-netMinor, account.currency),
                "reverses " + target.eventId + " (posted " + target.day
                        + ", value_date Day " + target.valueDate + ")");
        reversedTargets.add(target.eventId);
    }

    // ------------------------------------------------------------------ close of day

    private void assessOverdraftFee(String accountId, int day) {
        String key = accountId + ":" + day;
        if (feeKeys.contains(key)) {
            return;
        }
        Account account = accounts.get(accountId);
        Money trigger = balance(accountId, Integer.valueOf(day), null);
        if (!trigger.isNegative()) {
            return;
        }

        long feeMinor = (long) OVERDRAFT_FEE_MAJOR * account.currency.minorPerUnit();
        Money fee = Money.of(feeMinor, account.currency);
        LedgerEntry entry = appendEntry(
                "FEE:" + accountId + ":DAY" + day,
                KIND_FEE,
                accountId,
                day,
                day,
                fee.negate(),
                "overdraft fee assessed at close of Day " + day
                        + " (trigger closing balance " + trigger + ")");
        feeKeys.add(key);
        fees.add(new FeeAssessment(
                day,
                accountId,
                fee,
                trigger,
                balance(accountId, Integer.valueOf(day), null),
                entry.entryId,
                day));
    }

    private void accrueDailyInterest(String accountId, int day) {
        Account account = accounts.get(accountId);
        Money closing = balance(accountId, Integer.valueOf(day), null);
        long accrualMinor;
        if (closing.isPositive()) {
            accrualMinor = roundHalfAway(
                    closing.minor() * DAILY_INTEREST_NUMERATOR,
                    DAILY_INTEREST_DENOMINATOR);
        } else {
            accrualMinor = 0L;
        }
        accruals.add(new DailyAccrual(
                day,
                accountId,
                closing,
                Money.of(accrualMinor, account.currency)));
    }

    // ------------------------------------------------------------------ helpers

    private LedgerEntry appendEntry(String source,
                                    String kind,
                                    String accountId,
                                    int postedDay,
                                    int valueDate,
                                    Money amount,
                                    String memo) {
        Account account = requireAccount(accountId);
        if (amount.currency() != account.currency) {
            throw new IllegalArgumentException("entry currency does not match account");
        }
        entrySeq++;
        LedgerEntry entry = new LedgerEntry(
                String.format(Locale.ROOT, "LE-%04d", Integer.valueOf(entrySeq)),
                entrySeq,
                source,
                kind,
                accountId,
                postedDay,
                valueDate,
                amount,
                memo);
        entries.add(entry);
        return entry;
    }

    private void recordError(int day, String eventId, String code, String message) {
        errors.add(new ErrorRecord(day, eventId, code, message));
    }

    private Account requireAccount(String accountId) {
        if (accountId == null || !accounts.containsKey(accountId)) {
            throw new IllegalArgumentException("unknown account: " + accountId);
        }
        return accounts.get(accountId);
    }

    private void checkCurrency(Account account, Event event) {
        if (event.amount == null || event.amount.currency() != account.currency) {
            throw new IllegalArgumentException(
                    "event " + event.eventId + " currency does not match " + account.accountId);
        }
    }

    /**
     * Round an exact rational to an integer, halves away from zero.
     * Used for the 0.04% daily interest accrual, always with a positive base.
     */
    public static long roundHalfAway(long numerator, long denominator) {
        if (denominator <= 0L) {
            throw new IllegalArgumentException("denominator must be positive");
        }
        if (numerator >= 0L) {
            return (numerator + denominator / 2L) / denominator;
        }
        return -((-numerator + denominator / 2L) / denominator);
    }

    /**
     * Split a total into count parts differing by at most one minor unit.
     * The sum is always exactly totalMinor; earlier parts receive the remainder.
     */
    public static long[] splitInstalments(long totalMinor, int count) {
        if (count < 1) {
            throw new IllegalArgumentException("instalment count must be at least 1");
        }
        if (totalMinor < 0L) {
            throw new IllegalArgumentException("instalment total must be non-negative");
        }
        long base = totalMinor / count;
        int remainder = (int) (totalMinor % count);
        long[] parts = new long[count];
        for (int index = 0; index < count; index++) {
            parts[index] = base + (index < remainder ? 1L : 0L);
        }
        return parts;
    }
}
