package ledger;

/**
 * One immutable row in the append-only ledger entry log.
 * amount is signed: credits positive, debits/fees negative.
 */
public final class LedgerEntry {
    public final String entryId;
    public final int seq;
    public final String source;
    public final String kind;
    public final String accountId;
    public final int postedDay;
    public final int valueDate;
    public final Money amount;
    public final String memo;

    public LedgerEntry(String entryId,
                       int seq,
                       String source,
                       String kind,
                       String accountId,
                       int postedDay,
                       int valueDate,
                       Money amount,
                       String memo) {
        this.entryId = entryId;
        this.seq = seq;
        this.source = source;
        this.kind = kind;
        this.accountId = accountId;
        this.postedDay = postedDay;
        this.valueDate = valueDate;
        this.amount = amount;
        this.memo = memo == null ? "" : memo;
    }
}
