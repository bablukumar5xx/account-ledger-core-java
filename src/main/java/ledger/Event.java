package ledger;

/**
 * An immutable input event. Event records are never modified or removed.
 * "day" is the posting day; valueDate is the accounting date.
 */
public final class Event {
    public static final String CREDIT = "CREDIT";
    public static final String DEBIT = "DEBIT";
    public static final String AUTHORIZATION = "AUTHORIZATION";
    public static final String SETTLEMENT = "SETTLEMENT";
    public static final String REVERSAL = "REVERSAL";

    public final String eventId;
    public final int streamIndex;
    public final int day;
    public final String kind;
    public final int valueDate;
    public final String accountId;
    public final Money amount;
    public final String authId;
    public final String targetEventId;
    public final int instalments;
    public final String note;

    public Event(String eventId,
                 int streamIndex,
                 int day,
                 String kind,
                 int valueDate,
                 String accountId,
                 Money amount,
                 String authId,
                 String targetEventId,
                 int instalments,
                 String note) {
        this.eventId = eventId;
        this.streamIndex = streamIndex;
        this.day = day;
        this.kind = kind;
        this.valueDate = valueDate;
        this.accountId = accountId;
        this.amount = amount;
        this.authId = authId;
        this.targetEventId = targetEventId;
        this.instalments = instalments;
        this.note = note == null ? "" : note;
    }
}
