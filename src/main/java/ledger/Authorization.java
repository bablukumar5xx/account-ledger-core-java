package ledger;

/**
 * Authorization state machine record. Decisions are journaled as
 * AuthTransition entries; only the status/settlement fields change here,
 * and no event or ledger entry is touched.
 */
public final class Authorization {
    public static final String APPROVED = "APPROVED";
    public static final String DECLINED = "DECLINED";
    public static final String SETTLED = "SETTLED";

    public final String authId;
    public final String accountId;
    public final Money hold;
    public final int authorizedDay;
    public final Money availableAfter;

    private String status;
    private Money settledAmount;
    private Integer settledDay;

    public Authorization(String authId,
                         String accountId,
                         Money hold,
                         int authorizedDay,
                         String status,
                         Money availableAfter) {
        this.authId = authId;
        this.accountId = accountId;
        this.hold = hold;
        this.authorizedDay = authorizedDay;
        this.status = status;
        this.availableAfter = availableAfter;
    }

    public String status() {
        return status;
    }

    public Money settledAmount() {
        return settledAmount;
    }

    public Integer settledDay() {
        return settledDay;
    }

    void markSettled(Money amount, int day) {
        if (!APPROVED.equals(status)) {
            throw new IllegalStateException("only an approved authorization can settle");
        }
        this.status = SETTLED;
        this.settledAmount = amount;
        this.settledDay = Integer.valueOf(day);
    }
}
