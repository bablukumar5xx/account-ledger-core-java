package ledger;

/** A rejected business event. Replay records it and continues. */
public final class ErrorRecord {
    public final int day;
    public final String eventId;
    public final String code;
    public final String message;

    public ErrorRecord(int day, String eventId, String code, String message) {
        this.day = day;
        this.eventId = eventId;
        this.code = code;
        this.message = message;
    }
}
