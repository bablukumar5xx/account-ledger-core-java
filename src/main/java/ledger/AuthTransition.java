package ledger;

/** Immutable journal row for an authorization decision or state change. */
public final class AuthTransition {
    public final int day;
    public final String authId;
    public final String accountId;
    public final String fromStatus; // null on first decision
    public final String toStatus;
    public final Money hold;
    public final Money availableAfter;
    public final Money amount;      // settlement amount when SETTLED, else null
    public final String eventId;
    public final String reason;

    public AuthTransition(int day,
                          String authId,
                          String accountId,
                          String fromStatus,
                          String toStatus,
                          Money hold,
                          Money availableAfter,
                          Money amount,
                          String eventId,
                          String reason) {
        this.day = day;
        this.authId = authId;
        this.accountId = accountId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.hold = hold;
        this.availableAfter = availableAfter;
        this.amount = amount;
        this.eventId = eventId;
        this.reason = reason == null ? "" : reason;
    }
}
