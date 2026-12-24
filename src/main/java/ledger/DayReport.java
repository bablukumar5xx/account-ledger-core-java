package ledger;

import java.util.List;
import java.util.Map;

/**
 * Snapshot of one posting day's close. closingBalances are after fees and
 * before end-of-Day-6 interest capitalisation; finalBalances are after that
 * capitalisation (identical to closing on Days 1-5).
 */
public final class DayReport {
    public final int day;
    public final Map<String, Money> closingBalances;
    public final Map<String, Money> availableBalances;
    public final Map<String, Money> activeHolds;
    public final Map<String, String> authorizationStates;
    public final List<FeeAssessment> fees;
    public final List<DailyAccrual> accruals;
    public final List<AuthTransition> authTransitions;
    public final List<ErrorRecord> errors;

    // Filled for every day (copy of closingBalances) and replaced on Day 6.
    public Map<String, Money> finalBalances;
    // Filled only for Day 6.
    public Map<String, Money> capitalized;

    public DayReport(int day,
                     Map<String, Money> closingBalances,
                     Map<String, Money> availableBalances,
                     Map<String, Money> activeHolds,
                     Map<String, String> authorizationStates,
                     List<FeeAssessment> fees,
                     List<DailyAccrual> accruals,
                     List<AuthTransition> authTransitions,
                     List<ErrorRecord> errors,
                     Map<String, Money> finalBalances,
                     Map<String, Money> capitalized) {
        this.day = day;
        this.closingBalances = closingBalances;
        this.availableBalances = availableBalances;
        this.activeHolds = activeHolds;
        this.authorizationStates = authorizationStates;
        this.fees = fees;
        this.accruals = accruals;
        this.authTransitions = authTransitions;
        this.errors = errors;
        this.finalBalances = finalBalances;
        this.capitalized = capitalized;
    }
}
