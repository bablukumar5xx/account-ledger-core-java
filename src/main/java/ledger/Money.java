package ledger;

import java.util.Locale;

/**
 * An exact money value in integer minor units of its own currency.
 * No binary floating point is used anywhere in the ledger.
 */
public final class Money implements Comparable<Money> {
    private final long minor;
    private final Currency currency;

    private Money(long minor, Currency currency) {
        if (currency == null) {
            throw new IllegalArgumentException("currency is required");
        }
        this.minor = minor;
        this.currency = currency;
    }

    public static Money of(long minor, Currency currency) {
        return new Money(minor, currency);
    }

    public static Money zero(Currency currency) {
        return new Money(0L, currency);
    }

    public static Money parse(String text, Currency currency) {
        if (currency == null) {
            throw new IllegalArgumentException("currency is required");
        }
        if (text == null) {
            throw new IllegalArgumentException("amount text is required");
        }
        String s = text.trim().replace(",", "");
        int sign = 1;
        if (s.startsWith("-")) {
            sign = -1;
            s = s.substring(1);
        } else if (s.startsWith("+")) {
            s = s.substring(1);
        }
        if (s.isEmpty()) {
            throw new IllegalArgumentException("empty amount");
        }
        int firstDot = s.indexOf('.');
        if (firstDot >= 0 && firstDot != s.lastIndexOf('.')) {
            throw new IllegalArgumentException("not a decimal amount: " + text);
        }
        String whole;
        String frac;
        if (firstDot >= 0) {
            whole = s.substring(0, firstDot);
            frac = s.substring(firstDot + 1);
        } else {
            whole = s;
            frac = "";
        }
        if (!digits(whole) || (!frac.isEmpty() && !digits(frac))) {
            throw new IllegalArgumentException("not a decimal amount: " + text);
        }
        int places = currency.precision();
        if (frac.length() > places) {
            throw new IllegalArgumentException(
                    currency + " allows " + places + " decimal places, got " + text);
        }
        StringBuilder padded = new StringBuilder(frac);
        while (padded.length() < places) {
            padded.append('0');
        }
        long wholeMinor = Long.parseLong(whole) * currency.minorPerUnit();
        long fracMinor = padded.length() == 0 ? 0L : Long.parseLong(padded.toString());
        return new Money(sign * (wholeMinor + fracMinor), currency);
    }

    private static boolean digits(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    public long minor() {
        return minor;
    }

    public Currency currency() {
        return currency;
    }

    private void check(Money other) {
        if (other == null) {
            throw new IllegalArgumentException("other money is required");
        }
        if (other.currency != currency) {
            throw new IllegalArgumentException(
                    "currency mismatch: " + currency + " vs " + other.currency);
        }
    }

    public Money plus(Money other) {
        check(other);
        return new Money(minor + other.minor, currency);
    }

    public Money minus(Money other) {
        check(other);
        return new Money(minor - other.minor, currency);
    }

    public Money negate() {
        return new Money(-minor, currency);
    }

    public Money abs() {
        return new Money(Math.abs(minor), currency);
    }

    public boolean isNegative() {
        return minor < 0;
    }

    public boolean isPositive() {
        return minor > 0;
    }

    public String formatAmount() {
        long scale = currency.minorPerUnit();
        long absolute = Math.abs(minor);
        long whole = absolute / scale;
        long frac = absolute % scale;
        String sign = minor < 0 ? "-" : "";
        return sign + String.format(Locale.ROOT, "%,d.%0" + currency.precision() + "d", whole, frac);
    }

    @Override
    public int compareTo(Money other) {
        check(other);
        return Long.compare(minor, other.minor);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Money)) {
            return false;
        }
        Money other = (Money) obj;
        return minor == other.minor && currency == other.currency;
    }

    @Override
    public int hashCode() {
        return 31 * Long.valueOf(minor).hashCode() + currency.hashCode();
    }

    @Override
    public String toString() {
        return currency.name() + " " + formatAmount();
    }
}
