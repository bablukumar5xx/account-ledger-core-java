package ledger;

/**
 * The currencies in this exercise. AED has 2 decimal places (100 fils),
 * BHD has 3 decimal places (1000 mils). All amounts are integer minor units.
 */
public enum Currency {
    AED(2, 100),
    BHD(3, 1000);

    private final int precision;
    private final int minorPerUnit;

    Currency(int precision, int minorPerUnit) {
        this.precision = precision;
        this.minorPerUnit = minorPerUnit;
    }

    public int precision() {
        return precision;
    }

    public int minorPerUnit() {
        return minorPerUnit;
    }
}
