package ledger;

/** A daily interest memorandum. It becomes a ledger entry only at end of Day 6. */
public final class DailyAccrual {
    public final int day;
    public final String accountId;
    public final Money closingBalance;
    public final Money accrual;

    public DailyAccrual(int day, String accountId, Money closingBalance, Money accrual) {
        this.day = day;
        this.accountId = accountId;
        this.closingBalance = closingBalance;
        this.accrual = accrual;
    }
}
