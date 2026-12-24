package ledger;

/** One overdraft fee assessment at a day's close. */
public final class FeeAssessment {
    public final int day;
    public final String accountId;
    public final Money amount;
    public final Money triggerBalance;
    public final Money balanceAfterFee;
    public final String entryId;
    public final int valueDate;

    public FeeAssessment(int day,
                         String accountId,
                         Money amount,
                         Money triggerBalance,
                         Money balanceAfterFee,
                         String entryId,
                         int valueDate) {
        this.day = day;
        this.accountId = accountId;
        this.amount = amount;
        this.triggerBalance = triggerBalance;
        this.balanceAfterFee = balanceAfterFee;
        this.entryId = entryId;
        this.valueDate = valueDate;
    }
}
