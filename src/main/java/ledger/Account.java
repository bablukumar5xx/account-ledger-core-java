package ledger;

/** Immutable account definition. Opening balances in this exercise are zero. */
public final class Account {
    public final String accountId;
    public final Currency currency;
    public final Money openingBalance;

    public Account(String accountId, Currency currency, Money openingBalance) {
        this.accountId = accountId;
        this.currency = currency;
        this.openingBalance = openingBalance;
    }

    @Override
    public String toString() {
        return accountId + " (" + currency + ")";
    }
}
