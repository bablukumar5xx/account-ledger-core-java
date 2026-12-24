package ledger;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Passing core suite for the in-memory account ledger.
 *
 * Run with: ./test.sh (which compiles main + tests and runs this class).
 * The one deliberately failing test is a separate class,
 * ledger.FailingDesignTension, run with ./failing-test.sh.
 */
public final class LedgerTestSuite {
    private static final LedgerEngine ENGINE =
            new LedgerEngine(EventStream.accounts(), EventStream.events()).replay();

    private LedgerTestSuite() {
    }

    private static Money aed(String text) {
        return Money.parse(text, Currency.AED);
    }

    private static Money bhd(String text) {
        return Money.parse(text, Currency.BHD);
    }

    private static LedgerEngine freshReplay() {
        return new LedgerEngine(EventStream.accounts(), EventStream.events()).replay();
    }

    public static void main(String[] args) {
        moneyTests();
        helperTests();
        streamTests();
        replayBalanceTests();
        authorizationAndSettlementTests();
        overdraftFeeTests();
        interestTests();
        instalmentTests();
        reversalTests();
        auditTests();
        acceptanceCriteriaTests();
        outputTests();
        System.exit(TestKit.finish());
    }

    private static void moneyTests() {
        TestKit.test("money: AED is stored in two-decimal fils", new TestKit.Body() {
            public void run() {
                Money value = aed("1,200.00");
                TestKit.equal(120000L, value.minor());
                TestKit.equal(Currency.AED, value.currency());
                TestKit.equal("AED 1,200.00", value.toString());
            }
        });
        TestKit.test("money: BHD is stored in three-decimal mils", new TestKit.Body() {
            public void run() {
                Money value = bhd("10.000");
                TestKit.equal(10000L, value.minor());
                TestKit.equal(Currency.BHD, value.currency());
                TestKit.equal("BHD 10.000", value.toString());
                TestKit.equal(3334L, bhd("3.334").minor());
            }
        });
        TestKit.test("money: parsing rejects precision the currency does not have", new TestKit.Body() {
            public void run() {
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        aed("0.001");
                    }
                });
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        bhd("0.0001");
                    }
                });
            }
        });
        TestKit.test("money: negative amounts format cleanly", new TestKit.Body() {
            public void run() {
                TestKit.equal("AED -370.00", aed("-370.00").toString());
                TestKit.equal(-37000L, aed("-370.00").minor());
                TestKit.equal("BHD -0.001", bhd("-0.001").toString());
                TestKit.equal("AED 0.00", aed("0").toString());
                TestKit.equal("BHD 0.000", bhd("0").toString());
            }
        });
        TestKit.test("money: mixed currencies cannot be added, subtracted or compared", new TestKit.Body() {
            public void run() {
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        aed("1.00").plus(bhd("1.000"));
                    }
                });
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        aed("1.00").minus(bhd("1.000"));
                    }
                });
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        aed("1.00").compareTo(bhd("1.000"));
                    }
                });
                TestKit.check(!aed("1.00").equals(bhd("1.000")), "AED 1.00 must not equal BHD 1.000");
            }
        });
        TestKit.test("money: small decimal arithmetic is exact and never uses float", new TestKit.Body() {
            public void run() {
                TestKit.equal(aed("0.30"), aed("0.10").plus(aed("0.20")));
                // 0.1 + 0.2 in binary floating point is not exactly 0.3; here it is.
                TestKit.equal(30L, aed("0.10").plus(aed("0.20")).minor());
                TestKit.equal(bhd("10.000"), bhd("3.334").plus(bhd("3.333")).plus(bhd("3.333")));
            }
        });
        TestKit.test("money: Money is immutable by construction", new TestKit.Body() {
            public void run() throws Exception {
                for (String name : new String[]{"minor", "currency"}) {
                    Field field = Money.class.getDeclaredField(name);
                    TestKit.check(Modifier.isFinal(field.getModifiers()), name + " must be final");
                }
                TestKit.check(Modifier.isFinal(Money.class.getModifiers()), "Money class must be final");
            }
        });
    }

    private static void helperTests() {
        TestKit.test("helpers: roundHalfAway rounds halves away from zero", new TestKit.Body() {
            public void run() {
                TestKit.equal(1L, LedgerEngine.roundHalfAway(1L, 2L));
                TestKit.equal(2L, LedgerEngine.roundHalfAway(3L, 2L));
                TestKit.equal(-1L, LedgerEngine.roundHalfAway(-1L, 2L));
                TestKit.equal(-2L, LedgerEngine.roundHalfAway(-3L, 2L));
                TestKit.equal(19L, LedgerEngine.roundHalfAway(46500L * 4L, 10000L));
                TestKit.equal(18L, LedgerEngine.roundHalfAway(44000L * 4L, 10000L));
                TestKit.equal(4L, LedgerEngine.roundHalfAway(10000L * 4L, 10000L));
            }
        });
        TestKit.test("helpers: BHD instalments split 10000 mils as 3334 + 3333 + 3333", new TestKit.Body() {
            public void run() {
                long[] parts = LedgerEngine.splitInstalments(10000L, 3);
                TestKit.equal("[3334, 3333, 3333]", Arrays.toString(parts));
                TestKit.equal(10000L, parts[0] + parts[1] + parts[2]);
                TestKit.check(!Arrays.equals(parts, new long[]{3334L, 3334L, 3334L}),
                        "3 x 3334 is 10002, not 10000");
            }
        });
        TestKit.test("helpers: instalment split never drifts or loses a minor unit", new TestKit.Body() {
            public void run() {
                long[] totals = {0L, 1L, 2L, 5L, 100L, 10000L};
                int[] counts = {1, 2, 3, 4, 7};
                for (long total : totals) {
                    for (int count : counts) {
                        long[] parts = LedgerEngine.splitInstalments(total, count);
                        long sum = 0L;
                        long min = Long.MAX_VALUE;
                        long max = Long.MIN_VALUE;
                        for (long part : parts) {
                            sum += part;
                            min = Math.min(min, part);
                            max = Math.max(max, part);
                        }
                        TestKit.equal(total, sum);
                        TestKit.equal(count, parts.length);
                        TestKit.check(max - min <= 1L, "parts differ by more than one minor unit");
                    }
                }
            }
        });
        TestKit.test("helpers: invalid instalment and rounding inputs are refused", new TestKit.Body() {
            public void run() {
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        LedgerEngine.splitInstalments(10000L, 0);
                    }
                });
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        LedgerEngine.splitInstalments(-1L, 3);
                    }
                });
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        LedgerEngine.roundHalfAway(1L, 0L);
                    }
                });
            }
        });
    }

    private static void streamTests() {
        TestKit.test("stream: E1..E10 are listed in given order with stream indexes 1..10", new TestKit.Body() {
            public void run() {
                List<Event> events = EventStream.events();
                List<String> ids = new ArrayList<String>();
                for (Event event : events) {
                    ids.add(event.eventId);
                }
                TestKit.equal("[E1, E2, E3, E4, E5, E6, E7, E8, E9, E10]", ids.toString());
                for (int i = 0; i < events.size(); i++) {
                    TestKit.equal(i + 1, events.get(i).streamIndex);
                }
            }
        });
        TestKit.test("stream: E7 and E9 are posted later than their Day 2 value date", new TestKit.Body() {
            public void run() {
                Map<String, Event> byId = new LinkedHashMap<String, Event>();
                for (Event event : EventStream.events()) {
                    byId.put(event.eventId, event);
                }
                TestKit.equal(5, byId.get("E7").day);
                TestKit.equal(2, byId.get("E7").valueDate);
                TestKit.equal(6, byId.get("E9").day);
                TestKit.equal(2, byId.get("E9").valueDate);
                TestKit.equal("E7", byId.get("E9").targetEventId);
            }
        });
        TestKit.test("stream: E10 is a Day 5 credit of BHD 10.000 in three instalments", new TestKit.Body() {
            public void run() {
                Event e10 = null;
                for (Event event : EventStream.events()) {
                    if ("E10".equals(event.eventId)) {
                        e10 = event;
                    }
                }
                TestKit.check(e10 != null, "E10 must exist");
                TestKit.equal(5, e10.day);
                TestKit.equal(5, e10.valueDate);
                TestKit.equal(3, e10.instalments);
                TestKit.equal(bhd("10.000"), e10.amount);
                TestKit.equal(Event.CREDIT, e10.kind);
                TestKit.equal("ACC-002", e10.accountId);
            }
        });
        TestKit.test("stream: events() returns a fresh list, so callers cannot edit the stream", new TestKit.Body() {
            public void run() {
                List<Event> first = EventStream.events();
                first.clear();
                TestKit.equal(10, EventStream.events().size());
                TestKit.equal(2, EventStream.accounts().size());
            }
        });
        TestKit.test("stream: Event fields are final", new TestKit.Body() {
            public void run() throws Exception {
                for (Field field : Event.class.getDeclaredFields()) {
                    if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    TestKit.check(Modifier.isFinal(field.getModifiers()),
                            "Event." + field.getName() + " must be final");
                }
            }
        });
    }

    private static void replayBalanceTests() {
        TestKit.test("replay: closing balances at each day close", new TestKit.Body() {
            public void run() {
                String[][] expected = {
                        {"250.00", "0.000"},
                        {"250.00", "0.000"},
                        {"650.00", "0.000"},
                        {"465.00", "0.000"},
                        {"-180.00", "10.000"},
                        {"440.00", "10.000"}, // Day 6 figure is before interest capitalisation
                };
                for (int day = 1; day <= 6; day++) {
                    DayReport report = ENGINE.dayReport(day);
                    TestKit.equal(aed(expected[day - 1][0]), report.closingBalances.get("ACC-001"));
                    TestKit.equal(bhd(expected[day - 1][1]), report.closingBalances.get("ACC-002"));
                }
            }
        });
        TestKit.test("replay: final balances after end-of-Day-6 interest capitalisation", new TestKit.Body() {
            public void run() {
                DayReport day6 = ENGINE.dayReport(6);
                TestKit.equal(aed("440.83"), day6.finalBalances.get("ACC-001"));
                TestKit.equal(bhd("10.008"), day6.finalBalances.get("ACC-002"));
                TestKit.equal(aed("440.83"), ENGINE.currentLedgerBalance("ACC-001"));
                TestKit.equal(bhd("10.008"), ENGINE.currentLedgerBalance("ACC-002"));
                TestKit.equal(aed("440.83"), ENGINE.availableBalance("ACC-001"));
                TestKit.equal(bhd("10.008"), ENGINE.availableBalance("ACC-002"));
            }
        });
        TestKit.test("replay: ACC-001 available balance and active holds snapshots by day", new TestKit.Body() {
            public void run() {
                String[][] expected = {
                        {"250.00", "0.00"},
                        {"50.00", "200.00"},
                        {"450.00", "200.00"},
                        {"465.00", "0.00"},
                        {"-180.00", "0.00"},
                        {"440.00", "0.00"}, // snapshot before Day 6 capitalisation
                };
                for (int day = 1; day <= 6; day++) {
                    DayReport report = ENGINE.dayReport(day);
                    TestKit.equal(aed(expected[day - 1][0]), report.availableBalances.get("ACC-001"));
                    TestKit.equal(aed(expected[day - 1][1]), report.activeHolds.get("ACC-001"));
                }
            }
        });
        TestKit.test("replay: ACC-002 available balance and active holds snapshots", new TestKit.Body() {
            public void run() {
                for (int day = 1; day <= 4; day++) {
                    DayReport report = ENGINE.dayReport(day);
                    TestKit.equal(bhd("0.000"), report.availableBalances.get("ACC-002"));
                    TestKit.equal(bhd("0.000"), report.activeHolds.get("ACC-002"));
                }
                for (int day = 5; day <= 6; day++) {
                    DayReport report = ENGINE.dayReport(day);
                    TestKit.equal(bhd("10.000"), report.availableBalances.get("ACC-002"));
                    TestKit.equal(bhd("0.000"), report.activeHolds.get("ACC-002"));
                }
            }
        });
        TestKit.test("replay: every posting day 1..6 has a report and out-of-range days do not", new TestKit.Body() {
            public void run() {
                List<Integer> days = new ArrayList<Integer>();
                for (int day = 1; day <= 6; day++) {
                    days.add(Integer.valueOf(ENGINE.dayReport(day).day));
                }
                TestKit.equal("[1, 2, 3, 4, 5, 6]", days.toString());
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        ENGINE.dayReport(0);
                    }
                });
                TestKit.expectThrows(IllegalArgumentException.class, new TestKit.Body() {
                    public void run() {
                        ENGINE.dayReport(7);
                    }
                });
            }
        });
        TestKit.test("replay: replay() cannot run twice and double-book entries", new TestKit.Body() {
            public void run() {
                final LedgerEngine engine = freshReplay();
                TestKit.expectThrows(IllegalStateException.class, new TestKit.Body() {
                    public void run() {
                        engine.replay();
                    }
                });
                TestKit.equal(12, engine.entries().size());
            }
        });
    }

    private static void authorizationAndSettlementTests() {
        TestKit.test("settlement: unknown Auth-Z is rejected, moves no money, and Day 4 stays 465.00", new TestKit.Body() {
            public void run() {
                TestKit.equal(0, ENGINE.entriesForEvent("E6").size());
                List<ErrorRecord> e6Errors = new ArrayList<ErrorRecord>();
                for (ErrorRecord error : ENGINE.errors()) {
                    if ("E6".equals(error.eventId)) {
                        e6Errors.add(error);
                    }
                }
                TestKit.equal(1, e6Errors.size());
                ErrorRecord error = e6Errors.get(0);
                TestKit.equal(4, error.day);
                TestKit.equal("UNKNOWN_AUTHORIZATION", error.code);
                TestKit.contains(error.message, "Auth-Z");
                TestKit.check(!ENGINE.authorizations().containsKey("Auth-Z"), "Auth-Z must not be auto-created");
                TestKit.equal(aed("465.00"), ENGINE.dayReport(4).closingBalances.get("ACC-001"));
                TestKit.equal(aed("465.00"), ENGINE.closingBalance(4, "ACC-001", Integer.valueOf(4)));
            }
        });
        TestKit.test("settlement: Auth-A is approved on Day 2 and settles on Day 4", new TestKit.Body() {
            public void run() {
                Authorization auth = ENGINE.authorization("Auth-A");
                TestKit.equal(Authorization.SETTLED, auth.status());
                TestKit.equal("ACC-001", auth.accountId);
                TestKit.equal(aed("200.00"), auth.hold);
                TestKit.equal(2, auth.authorizedDay);
                TestKit.equal(aed("185.00"), auth.settledAmount());
                TestKit.equal(Integer.valueOf(4), auth.settledDay());

                List<AuthTransition> changes = new ArrayList<AuthTransition>();
                for (AuthTransition change : ENGINE.authTransitions()) {
                    if ("Auth-A".equals(change.authId)) {
                        changes.add(change);
                    }
                }
                TestKit.equal(2, changes.size());
                TestKit.equal(2, changes.get(0).day);
                TestKit.equal(null, changes.get(0).fromStatus);
                TestKit.equal(Authorization.APPROVED, changes.get(0).toStatus);
                TestKit.equal(aed("200.00"), changes.get(0).hold);
                TestKit.equal(aed("50.00"), changes.get(0).availableAfter);

                TestKit.equal(4, changes.get(1).day);
                TestKit.equal(Authorization.APPROVED, changes.get(1).fromStatus);
                TestKit.equal(Authorization.SETTLED, changes.get(1).toStatus);
                TestKit.equal(aed("185.00"), changes.get(1).amount);
                TestKit.equal(aed("465.00"), changes.get(1).availableAfter);
            }
        });
        TestKit.test("settlement: Auth-A books a debit of 185.00 and releases the whole 200.00 hold", new TestKit.Body() {
            public void run() {
                List<LedgerEntry> entries = ENGINE.entriesForEvent("E5");
                TestKit.equal(1, entries.size());
                LedgerEntry entry = entries.get(0);
                TestKit.equal("SETTLEMENT_DEBIT", entry.kind);
                TestKit.equal(aed("-185.00"), entry.amount);
                TestKit.equal(4, entry.postedDay);
                TestKit.equal(4, entry.valueDate);
                // The unused 15.00 is available again on Day 4.
                DayReport day4 = ENGINE.dayReport(4);
                TestKit.equal(aed("0.00"), day4.activeHolds.get("ACC-001"));
                TestKit.equal(aed("465.00"), day4.availableBalances.get("ACC-001"));
            }
        });
        TestKit.test("settlement: Auth-B is declined, not merely left unsettled", new TestKit.Body() {
            public void run() {
                Authorization auth = ENGINE.authorization("Auth-B");
                TestKit.equal(Authorization.DECLINED, auth.status());
                TestKit.equal(aed("90.00"), auth.hold);
                TestKit.equal(aed("-245.00"), auth.availableAfter);
                TestKit.equal(0, ENGINE.entriesForEvent("E8").size());
                TestKit.equal(null, auth.settledAmount());

                List<AuthTransition> changes = new ArrayList<AuthTransition>();
                for (AuthTransition change : ENGINE.authTransitions()) {
                    if ("Auth-B".equals(change.authId)) {
                        changes.add(change);
                    }
                }
                TestKit.equal(1, changes.size());
                TestKit.equal(5, changes.get(0).day);
                TestKit.equal(Authorization.DECLINED, changes.get(0).toStatus);
                TestKit.equal(aed("-245.00"), changes.get(0).availableAfter);
                TestKit.equal("AVAILABLE_BELOW_ZERO", changes.get(0).reason);
                TestKit.equal(aed("0.00"), ENGINE.dayReport(5).activeHolds.get("ACC-001"));
            }
        });
        TestKit.test("settlement: authorization state snapshots are per day, not the final state", new TestKit.Body() {
            public void run() {
                TestKit.equal("{}", ENGINE.dayReport(1).authorizationStates.toString());
                TestKit.equal("{Auth-A=APPROVED}", ENGINE.dayReport(2).authorizationStates.toString());
                TestKit.equal("{Auth-A=APPROVED}", ENGINE.dayReport(3).authorizationStates.toString());
                TestKit.equal("{Auth-A=SETTLED}", ENGINE.dayReport(4).authorizationStates.toString());
                TestKit.equal("{Auth-A=SETTLED, Auth-B=DECLINED}",
                        ENGINE.dayReport(5).authorizationStates.toString());
                TestKit.equal("{Auth-A=SETTLED, Auth-B=DECLINED}",
                        ENGINE.dayReport(6).authorizationStates.toString());
            }
        });
        TestKit.test("authorization: an approved hold is not a ledger entry", new TestKit.Body() {
            public void run() {
                TestKit.equal(0, ENGINE.entriesForEvent("E3").size());
                TestKit.equal(aed("250.00"), ENGINE.dayReport(2).closingBalances.get("ACC-001"));
                TestKit.equal(aed("50.00"), ENGINE.dayReport(2).availableBalances.get("ACC-001"));
            }
        });
        TestKit.test("errors: UNKNOWN_AUTHORIZATION on E6 is the only error in the stream", new TestKit.Body() {
            public void run() {
                TestKit.equal(1, ENGINE.errors().size());
                TestKit.equal("UNKNOWN_AUTHORIZATION", ENGINE.errors().get(0).code);
            }
        });
    }

    private static void overdraftFeeTests() {
        TestKit.test("fees: exactly one overdraft fee, assessed on Day 5", new TestKit.Body() {
            public void run() {
                TestKit.equal(1, ENGINE.fees().size());
                FeeAssessment fee = ENGINE.fees().get(0);
                TestKit.equal(5, fee.day);
                TestKit.equal("ACC-001", fee.accountId);
                TestKit.equal(5, fee.valueDate);
                TestKit.equal(aed("25.00"), fee.amount);
                TestKit.equal(aed("-155.00"), fee.triggerBalance);
                TestKit.equal(aed("-180.00"), fee.balanceAfterFee);
            }
        });
        TestKit.test("fees: the fee is a ledger entry with value_date equal to the day assessed", new TestKit.Body() {
            public void run() {
                List<LedgerEntry> entries = ENGINE.entriesForEvent("FEE:ACC-001:DAY5");
                TestKit.equal(1, entries.size());
                LedgerEntry entry = entries.get(0);
                TestKit.equal("FEE", entry.kind);
                TestKit.equal(aed("-25.00"), entry.amount);
                TestKit.equal(5, entry.postedDay);
                TestKit.equal(5, entry.valueDate);
            }
        });
        TestKit.test("fees: no fee exists on Day 2 or Day 4", new TestKit.Body() {
            public void run() {
                List<Integer> feeDays = new ArrayList<Integer>();
                for (LedgerEntry entry : ENGINE.entries()) {
                    if ("FEE".equals(entry.kind)) {
                        feeDays.add(Integer.valueOf(entry.postedDay));
                    }
                }
                TestKit.equal("[5]", feeDays.toString());
                for (FeeAssessment fee : ENGINE.fees()) {
                    TestKit.check(fee.day != 2 && fee.day != 4, "fee must not be assessed on Day 2 or Day 4");
                }
            }
        });
        TestKit.test("fees: ACC-002 never closes negative and is never charged a fee", new TestKit.Body() {
            public void run() {
                for (FeeAssessment fee : ENGINE.fees()) {
                    TestKit.check(!"ACC-002".equals(fee.accountId), "BHD account must not be charged");
                }
            }
        });
        TestKit.test("fees: a synthetic closing balance of exactly zero triggers no fee", new TestKit.Body() {
            public void run() {
                List<Account> accounts = Arrays.asList(
                        new Account("T-001", Currency.AED, Money.zero(Currency.AED)));
                List<Event> events = Arrays.asList(
                        credit("T1", 1, 1, "T-001", aed("100.00"), null, 1),
                        debit("T2", 2, 1, "T-001", aed("100.00"), 1));
                LedgerEngine engine = new LedgerEngine(accounts, events).replay();
                TestKit.equal(0, engine.fees().size());
                TestKit.equal(aed("0.00"), engine.currentLedgerBalance("T-001"));
            }
        });
        TestKit.test("fees: once per account per day; a still-negative next day is charged again", new TestKit.Body() {
            public void run() {
                List<Account> accounts = Arrays.asList(
                        new Account("T-001", Currency.AED, Money.zero(Currency.AED)));
                List<Event> events = Arrays.asList(
                        credit("T1", 1, 1, "T-001", aed("100.00"), null, 1),
                        debit("T2", 2, 1, "T-001", aed("150.00"), 1),
                        debit("T3", 3, 1, "T-001", aed("10.00"), 1));
                LedgerEngine engine = new LedgerEngine(accounts, events).replay();
                // Day 1 pre-fee: 100 - 150 - 10 = -60.00. One 25.00 fee, closes -85.00.
                // With no later events the balance stays negative, so one fee is
                // assessed at each of the six closes: -60 - 6 * 25 = -210.00.
                // There are never two fees on the same day.
                TestKit.equal(6, engine.fees().size());
                TestKit.equal(1, engine.fees().get(0).day);
                TestKit.equal(aed("-60.00"), engine.fees().get(0).triggerBalance);
                TestKit.equal(aed("-85.00"), engine.fees().get(0).balanceAfterFee);
                for (int index = 0; index < 6; index++) {
                    FeeAssessment fee = engine.fees().get(index);
                    TestKit.equal(index + 1, fee.day);
                    TestKit.equal(aed("25.00"), fee.amount);
                }
                TestKit.equal(aed("-110.00"), engine.fees().get(1).balanceAfterFee);
                TestKit.equal(aed("-210.00"), engine.currentLedgerBalance("T-001"));
            }
        });
    }

    private static void interestTests() {
        TestKit.test("interest: ACC-001 daily rounded accruals are 0.10, 0.10, 0.26, 0.19, 0.00, 0.18", new TestKit.Body() {
            public void run() {
                String[] expected = {"0.10", "0.10", "0.26", "0.19", "0.00", "0.18"};
                for (int day = 1; day <= 6; day++) {
                    TestKit.equal(aed(expected[day - 1]), ENGINE.accrualFor("ACC-001", day).accrual);
                }
            }
        });
        TestKit.test("interest: ACC-002 daily rounded accruals are four zeros, then 0.004 and 0.004", new TestKit.Body() {
            public void run() {
                String[] expected = {"0.000", "0.000", "0.000", "0.000", "0.004", "0.004"};
                for (int day = 1; day <= 6; day++) {
                    TestKit.equal(bhd(expected[day - 1]), ENGINE.accrualFor("ACC-002", day).accrual);
                }
            }
        });
        TestKit.test("interest: accrual bases include the fee and exclude capitalisation", new TestKit.Body() {
            public void run() {
                String[] expected = {"250.00", "250.00", "650.00", "465.00", "-180.00", "440.00"};
                for (int day = 1; day <= 6; day++) {
                    TestKit.equal(aed(expected[day - 1]),
                            ENGINE.accrualFor("ACC-001", day).closingBalance);
                }
                for (int day = 1; day <= 4; day++) {
                    TestKit.equal(bhd("0.000"), ENGINE.accrualFor("ACC-002", day).closingBalance);
                }
                for (int day = 5; day <= 6; day++) {
                    TestKit.equal(bhd("10.000"), ENGINE.accrualFor("ACC-002", day).closingBalance);
                }
            }
        });
        TestKit.test("interest: zero or negative closing balances earn exactly zero", new TestKit.Body() {
            public void run() {
                for (int day = 1; day <= 4; day++) {
                    TestKit.equal(bhd("0.000"), ENGINE.accrualFor("ACC-002", day).accrual);
                }
                TestKit.equal(aed("0.00"), ENGINE.accrualFor("ACC-001", 5).accrual);
            }
        });
        TestKit.test("interest: capitalised credit equals the exact sum of rounded daily accruals", new TestKit.Body() {
            public void run() {
                Map<String, Money> expected = new LinkedHashMap<String, Money>();
                expected.put("ACC-001", aed("0.83"));
                expected.put("ACC-002", bhd("0.008"));
                for (Map.Entry<String, Money> item : expected.entrySet()) {
                    String accountId = item.getKey();
                    TestKit.equal(item.getValue(), ENGINE.totalAccrued(accountId));
                    TestKit.equal(ENGINE.totalAccrued(accountId),
                            ENGINE.interestCapitalized().get(accountId));
                    List<LedgerEntry> capitals = new ArrayList<LedgerEntry>();
                    for (LedgerEntry entry : ENGINE.entries()) {
                        if ("INTEREST_CAPITALISATION".equals(entry.kind)
                                && accountId.equals(entry.accountId)) {
                            capitals.add(entry);
                        }
                    }
                    TestKit.equal(1, capitals.size());
                    TestKit.equal(ENGINE.totalAccrued(accountId), capitals.get(0).amount);
                    TestKit.equal(6, capitals.get(0).postedDay);
                    TestKit.equal(6, capitals.get(0).valueDate);
                }
            }
        });
        TestKit.test("interest: ACC-001 total is 0.83, not the single-rounded 0.82", new TestKit.Body() {
            public void run() {
                // Unrounded: 0.1 + 0.1 + 0.26 + 0.186 + 0 + 0.176 = 0.822 -> once-rounded 0.82.
                // Sum of rounded daily accruals: 0.10 + 0.10 + 0.26 + 0.19 + 0 + 0.18 = 0.83.
                long total = 0L;
                for (int day = 1; day <= 6; day++) {
                    total += ENGINE.accrualFor("ACC-001", day).accrual.minor();
                }
                TestKit.equal(83L, total);
                TestKit.equal(aed("0.83"), ENGINE.interestCapitalized().get("ACC-001"));
                TestKit.notEqual(aed("0.82"), ENGINE.interestCapitalized().get("ACC-001"));
            }
        });
        TestKit.test("interest: no capitalization entry is booked for a zero-interest account", new TestKit.Body() {
            public void run() {
                List<Account> accounts = Arrays.asList(
                        new Account("T-001", Currency.AED, Money.zero(Currency.AED)));
                List<Event> events = Arrays.asList(
                        credit("T1", 1, 1, "T-001", aed("100.00"), null, 1),
                        debit("T2", 2, 1, "T-001", aed("200.00"), 1));
                LedgerEngine engine = new LedgerEngine(accounts, events).replay();
                TestKit.equal(aed("0.00"), engine.interestCapitalized().get("T-001"));
                TestKit.equal(null, engine.interestEntries().get("T-001"));
                // 100 - 200 = -100, then six daily 25.00 fees because it stays negative.
                TestKit.equal(aed("-250.00"), engine.currentLedgerBalance("T-001"));
            }
        });
    }

    private static void instalmentTests() {
        TestKit.test("instalments: E10 posts BHD 3.334, 3.333, 3.333 on Day 5, all value_date Day 5", new TestKit.Body() {
            public void run() {
                List<LedgerEntry> entries = ENGINE.entriesForEvent("E10");
                TestKit.equal(3, entries.size());
                TestKit.equal(bhd("3.334"), entries.get(0).amount);
                TestKit.equal(bhd("3.333"), entries.get(1).amount);
                TestKit.equal(bhd("3.333"), entries.get(2).amount);
                long sum = 0L;
                for (LedgerEntry entry : entries) {
                    sum += entry.amount.minor();
                    TestKit.equal(5, entry.postedDay);
                    TestKit.equal(5, entry.valueDate);
                    TestKit.equal("INSTALMENT", entry.kind);
                    TestKit.equal("ACC-002", entry.accountId);
                    TestKit.equal("E10", entry.source);
                }
                TestKit.equal(10000L, sum);
            }
        });
        TestKit.test("instalments: three times BHD 3.334 would be 10002 mils, not 10000", new TestKit.Body() {
            public void run() {
                TestKit.equal(10002L, bhd("3.334").minor() * 3L);
                TestKit.check(bhd("3.334").minor() * 3L != bhd("10.000").minor(),
                        "3 x 3.334 must not equal 10.000");
            }
        });
    }

    private static void reversalTests() {
        TestKit.test("reversal: E9 is appended; E7 remains unchanged in the log", new TestKit.Body() {
            public void run() {
                List<LedgerEntry> e7 = ENGINE.entriesForEvent("E7");
                TestKit.equal(1, e7.size());
                LedgerEntry original = e7.get(0);
                TestKit.equal("DEBIT", original.kind);
                TestKit.equal(aed("-620.00"), original.amount);
                TestKit.equal(5, original.postedDay);
                TestKit.equal(2, original.valueDate);

                List<LedgerEntry> e9 = ENGINE.entriesForEvent("E9");
                TestKit.equal(1, e9.size());
                LedgerEntry reversal = e9.get(0);
                TestKit.equal("REVERSAL", reversal.kind);
                TestKit.equal(aed("620.00"), reversal.amount);
                TestKit.equal(6, reversal.postedDay);
                TestKit.equal(2, reversal.valueDate);
                TestKit.contains(reversal.memo, "E7");
                TestKit.equal(original, ENGINE.entriesForEvent("E7").get(0));
            }
        });
        TestKit.test("reversal: after E9 the principal is back, but the Day 5 fee is not", new TestKit.Body() {
            public void run() {
                TestKit.equal(aed("465.00"), ENGINE.closingBalance(4, "ACC-001", Integer.valueOf(4)));
                for (FeeAssessment fee : ENGINE.fees()) {
                    TestKit.check(fee.day > 4, "no fee may exist through Day 4");
                }
                // Before capitalisation, excluding the Day 6 interest credit: 440.00.
                Money beforeInterest = ENGINE.balance("ACC-001", null, null, "INTEREST_CAPITALISATION");
                TestKit.equal(aed("440.00"), beforeInterest);
                TestKit.equal(1, ENGINE.fees().size());
                TestKit.equal(5, ENGINE.fees().get(0).day);
                List<LedgerEntry> feeEntries = new ArrayList<LedgerEntry>();
                for (LedgerEntry entry : ENGINE.entries()) {
                    if ("FEE".equals(entry.kind)) {
                        feeEntries.add(entry);
                    }
                }
                TestKit.equal(1, feeEntries.size());
                TestKit.equal(aed("-25.00"), feeEntries.get(0).amount);
                TestKit.equal(aed("440.83"), ENGINE.currentLedgerBalance("ACC-001"));
                TestKit.notEqual(aed("465.00"), ENGINE.currentLedgerBalance("ACC-001"));
            }
        });
        TestKit.test("reversal: a synthetic reversal of a multi-entry event nets its full sum", new TestKit.Body() {
            public void run() {
                List<Account> accounts = EventStream.accounts();
                List<Event> events = new ArrayList<Event>(EventStream.events());
                Event reverseE10 = new Event("T-REV", 11, 6, Event.REVERSAL, 6, "ACC-002",
                        null, null, "E10", 1, "synthetic reversal of all three instalments");
                events.add(reverseE10);
                LedgerEngine engine = new LedgerEngine(accounts, events).replay();
                TestKit.equal(1, engine.entriesForEvent("T-REV").size());
                TestKit.equal(bhd("-10.000"), engine.entriesForEvent("T-REV").get(0).amount);
                // Day 5 earned 0.004 on 10.000; Day 6 closes at 0.000 and earns zero.
                TestKit.equal(bhd("0.004"), engine.interestCapitalized().get("ACC-002"));
                TestKit.equal(bhd("0.004"), engine.currentLedgerBalance("ACC-002"));
                // The three original E10 entries are still present and untouched.
                TestKit.equal(3, engine.entriesForEvent("E10").size());
            }
        });
    }

    private static void auditTests() {
        TestKit.test("audit: replay does not edit the event stream", new TestKit.Body() {
            public void run() {
                List<Account> accounts = EventStream.accounts();
                List<Event> events = EventStream.events();
                List<Event> before = new ArrayList<Event>(events);
                LedgerEngine engine = new LedgerEngine(accounts, events).replay();
                TestKit.equal(before, engine.events());
                TestKit.equal(before, events);
            }
        });
        TestKit.test("audit: entry log is complete, sequential and append-only", new TestKit.Body() {
            public void run() {
                List<LedgerEntry> entries = ENGINE.entries();
                // 6 ACC-001 event entries (E1,E2,E4,E5,E7,E9) + 3 BHD instalments
                // + 1 fee + 2 capitalisation credits = 12.
                TestKit.equal(12, entries.size());
                for (int i = 0; i < entries.size(); i++) {
                    int seq = i + 1;
                    TestKit.equal(seq, entries.get(i).seq);
                    TestKit.equal(String.format("LE-%04d", Integer.valueOf(seq)), entries.get(i).entryId);
                }
                TestKit.expectThrows(UnsupportedOperationException.class, new TestKit.Body() {
                    public void run() {
                        ENGINE.entries().add(ENGINE.entries().get(0));
                    }
                });
                List<String> sources = new ArrayList<String>();
                for (LedgerEntry entry : entries) {
                    sources.add(entry.source);
                }
                for (String eventId : new String[]{"E1", "E2", "E4", "E5", "E7", "E9"}) {
                    TestKit.equal(1, Collections.frequency(sources, eventId));
                }
                TestKit.equal(3, Collections.frequency(sources, "E10"));
                TestKit.equal(0, Collections.frequency(sources, "E6"));
                TestKit.equal(0, Collections.frequency(sources, "E3"));
                TestKit.equal(0, Collections.frequency(sources, "E8"));
                TestKit.equal(1, Collections.frequency(sources, "FEE:ACC-001:DAY5"));
                TestKit.equal(1, Collections.frequency(sources, "INTEREST:ACC-001"));
                TestKit.equal(1, Collections.frequency(sources, "INTEREST:ACC-002"));
            }
        });
        TestKit.test("audit: entries and authorization views cannot be mutated by callers", new TestKit.Body() {
            public void run() {
                TestKit.expectThrows(UnsupportedOperationException.class, new TestKit.Body() {
                    public void run() {
                        ENGINE.authorizations().clear();
                    }
                });
                TestKit.expectThrows(UnsupportedOperationException.class, new TestKit.Body() {
                    public void run() {
                        ENGINE.dayReport(1).closingBalances.clear();
                    }
                });
                TestKit.expectThrows(UnsupportedOperationException.class, new TestKit.Body() {
                    public void run() {
                        ENGINE.fees().clear();
                    }
                });
            }
        });
        TestKit.test("audit: LedgerEntry fields are final", new TestKit.Body() {
            public void run() throws Exception {
                for (Field field : LedgerEntry.class.getDeclaredFields()) {
                    if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    TestKit.check(Modifier.isFinal(field.getModifiers()),
                            "LedgerEntry." + field.getName() + " must be final");
                }
                TestKit.check(Modifier.isFinal(LedgerEntry.class.getModifiers()),
                        "LedgerEntry class must be final");
            }
        });
    }

    private static void acceptanceCriteriaTests() {
        TestKit.test("criterion 1 (accepted): Day 2 restated at end of Day 5 before fees is AED -370.00", new TestKit.Body() {
            public void run() {
                Money restated = ENGINE.balance("ACC-001", Integer.valueOf(2), Integer.valueOf(5), "FEE");
                TestKit.equal(aed("-370.00"), restated);
                // What was printed at the close of Day 2 itself was the then-known 250.00.
                TestKit.equal(aed("250.00"), ENGINE.dayReport(2).closingBalances.get("ACC-001"));
                // E9, posted Day 6 with value_date Day 2, restores the Day 2 view to 250.00.
                TestKit.equal(aed("250.00"),
                        ENGINE.balance("ACC-001", Integer.valueOf(2), Integer.valueOf(6)));
            }
        });
        TestKit.test("criterion 2 (refused): the fee is on Day 5, not Day 2", new TestKit.Body() {
            public void run() {
                TestKit.equal(1, ENGINE.fees().size());
                TestKit.equal(5, ENGINE.fees().get(0).day);
                TestKit.equal(5, ENGINE.fees().get(0).valueDate);
                TestKit.equal(aed("-155.00"), ENGINE.fees().get(0).triggerBalance);
                for (FeeAssessment fee : ENGINE.fees()) {
                    TestKit.check(fee.day != 2, "there must be no Day 2 fee");
                }
            }
        });
        TestKit.test("criterion 3 (accepted): Auth-A settlement on Day 4 is accepted", new TestKit.Body() {
            public void run() {
                Authorization auth = ENGINE.authorization("Auth-A");
                TestKit.equal(Authorization.SETTLED, auth.status());
                TestKit.equal(aed("185.00"), auth.settledAmount());
                TestKit.equal(1, ENGINE.entriesForEvent("E5").size());
                List<ErrorRecord> nonE6 = new ArrayList<ErrorRecord>();
                for (ErrorRecord error : ENGINE.errors()) {
                    if (!"E6".equals(error.eventId)) {
                        nonE6.add(error);
                    }
                }
                TestKit.equal(0, nonE6.size());
            }
        });
        TestKit.test("criterion 4 (accepted): unknown-auth settlement is refused and no funds leave", new TestKit.Body() {
            public void run() {
                TestKit.equal(0, ENGINE.entriesForEvent("E6").size());
                List<ErrorRecord> e6 = new ArrayList<ErrorRecord>();
                for (ErrorRecord error : ENGINE.errors()) {
                    if ("E6".equals(error.eventId)) {
                        e6.add(error);
                    }
                }
                TestKit.equal(1, e6.size());
                TestKit.equal("UNKNOWN_AUTHORIZATION", e6.get(0).code);
                TestKit.equal(aed("465.00"), ENGINE.dayReport(4).closingBalances.get("ACC-001"));
            }
        });
        TestKit.test("criterion 5 (rule accepted, antecedent false): Auth-B fails the approval test", new TestKit.Body() {
            public void run() {
                // The hold rule is visible on approved Auth-A...
                TestKit.equal(aed("250.00"), ENGINE.dayReport(2).closingBalances.get("ACC-001"));
                TestKit.equal(aed("200.00"), ENGINE.dayReport(2).activeHolds.get("ACC-001"));
                TestKit.equal(aed("50.00"), ENGINE.dayReport(2).availableBalances.get("ACC-001"));
                TestKit.equal(0, ENGINE.entriesForEvent("E3").size());
                // ...but Auth-B's available balance after its hold would be -245.00.
                TestKit.equal(Authorization.DECLINED, ENGINE.authorization("Auth-B").status());
                TestKit.equal(aed("-245.00"), ENGINE.authorization("Auth-B").availableAfter);
            }
        });
        TestKit.test("criterion 6 (refused): E9 does not restore fees or the pre-E7 balance", new TestKit.Body() {
            public void run() {
                TestKit.equal(aed("465.00"), ENGINE.closingBalance(4, "ACC-001", Integer.valueOf(4)));
                for (FeeAssessment fee : ENGINE.fees()) {
                    TestKit.check(fee.day > 4, "no fee may exist through Day 4");
                }
                TestKit.equal(1, ENGINE.fees().size());
                TestKit.equal(aed("0.83"), ENGINE.interestCapitalized().get("ACC-001"));
                TestKit.equal(aed("440.83"), ENGINE.currentLedgerBalance("ACC-001"));
                TestKit.notEqual(aed("465.00"), ENGINE.currentLedgerBalance("ACC-001"));
            }
        });
        TestKit.test("criterion 7 (refused): the three BHD instalments are not each 3.334", new TestKit.Body() {
            public void run() {
                List<Money> parts = new ArrayList<Money>();
                for (LedgerEntry entry : ENGINE.entriesForEvent("E10")) {
                    parts.add(entry.amount);
                }
                TestKit.equal("[BHD 3.334, BHD 3.333, BHD 3.333]", parts.toString());
                long sum = 0L;
                for (Money part : parts) {
                    sum += part.minor();
                }
                TestKit.equal(10000L, sum);
                TestKit.equal(10002L, 3L * bhd("3.334").minor());
            }
        });
        TestKit.test("criterion 8 (refused): no rounding remainder is discarded", new TestKit.Body() {
            public void run() {
                long[] roundedDaily = {10L, 10L, 26L, 19L, 0L, 18L};
                long sum = 0L;
                for (int day = 1; day <= 6; day++) {
                    long actual = ENGINE.accrualFor("ACC-001", day).accrual.minor();
                    TestKit.equal(roundedDaily[day - 1], actual);
                    sum += actual;
                }
                TestKit.equal(83L, sum);
                TestKit.equal(sum, ENGINE.interestCapitalized().get("ACC-001").minor());
                TestKit.equal(aed("0.83"), ENGINE.interestCapitalized().get("ACC-001"));
                TestKit.notEqual(aed("0.82"), ENGINE.interestCapitalized().get("ACC-001"));
            }
        });
    }

    private static void outputTests() {
        TestKit.test("output: rendered replay has each day and the key facts", new TestKit.Body() {
            public void run() {
                String text = Replay.render(freshReplay());
                for (int day = 1; day <= 6; day++) {
                    TestKit.contains(text, "DAY " + day);
                }
                String[] needles = {
                        "AED -370.00",
                        "FEE: ACC-001 AED 25.00 overdraft fee assessed once on Day 5",
                        "Auth-A APPROVED",
                        "Auth-A SETTLED",
                        "Auth-B DECLINED",
                        "UNKNOWN_AUTHORIZATION [E6, Day 4]",
                        "Interest capitalised as one credit per account at end of Day 6: "
                                + "ACC-001 +AED 0.83; ACC-002 +BHD 0.008",
                        "Final closing ledger balance (after capitalisation): "
                                + "ACC-001 AED 440.83; ACC-002 BHD 10.008",
                        "BHD 3.334",
                        "BHD 3.333",
                };
                for (String needle : needles) {
                    TestKit.contains(text, needle);
                }
            }
        });
        TestKit.test("output: Day 1 and Day 2 authorization lines do not leak final state", new TestKit.Body() {
            public void run() {
                String text = Replay.render(freshReplay());
                String day1 = text.split("DAY 1", 2)[1].split("DAY 2", 2)[0];
                TestKit.contains(day1, "Authorizations: none yet");
                TestKit.notContains(day1, "SETTLED");
                String day2 = text.split("DAY 2", 2)[1].split("DAY 3", 2)[0];
                TestKit.contains(day2, "Auth-A APPROVED");
                TestKit.notContains(day2, "Auth-A=SETTLED");
            }
        });
        TestKit.test("output: summary matches the engine totals", new TestKit.Body() {
            public void run() {
                String text = Replay.render(freshReplay());
                TestKit.check(text.startsWith("IN-MEMORY ACCOUNT LEDGER CORE - 6-DAY REPLAY"),
                        "report header");
                TestKit.contains(text, "Overdraft fees assessed: 1");
                TestKit.contains(text,
                        "ACC-001: total daily accruals AED 0.83; capitalised AED 0.83; final ledger balance AED 440.83");
                TestKit.contains(text,
                        "ACC-002: total daily accruals BHD 0.008; capitalised BHD 0.008; final ledger balance BHD 10.008");
            }
        });
    }

    private static Event credit(String eventId, int streamIndex, int day, String accountId,
                                Money amount, String note, int instalments) {
        return new Event(eventId, streamIndex, day, Event.CREDIT, day, accountId,
                amount, null, null, instalments, note);
    }

    private static Event debit(String eventId, int streamIndex, int day, String accountId,
                               Money amount, int valueDate) {
        return new Event(eventId, streamIndex, day, Event.DEBIT, valueDate, accountId,
                amount, null, null, 1, "");
    }
}
