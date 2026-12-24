package ledger;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A tiny test harness, so both the passing suite and the deliberate failing
 * test run with only the JDK. No JUnit, no Maven downloads, no plugins.
 */
final class TestKit {
    interface Body {
        void run() throws Exception;
    }

    private static int passed = 0;
    private static final List<String> failures = new ArrayList<String>();

    private TestKit() {
    }

    static void test(String name, Body body) {
        try {
            body.run();
            passed++;
            System.out.println("PASS  " + name);
        } catch (Throwable failure) {
            failures.add(name + " -> " + failure);
            System.out.println("FAIL  " + name + " -> " + failure);
            StackTraceElement[] trace = failure.getStackTrace();
            for (int i = 0; i < Math.min(trace.length, 4); i++) {
                System.out.println("        at " + trace[i]);
            }
        }
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    static void equal(long expected, long actual) {
        equal(Long.valueOf(expected), Long.valueOf(actual));
    }

    static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    static void notEqual(Object unexpected, Object actual) {
        if (Objects.equals(unexpected, actual)) {
            throw new AssertionError("did not expect <" + actual + ">");
        }
    }

    static void contains(String text, String needle) {
        if (text == null || !text.contains(needle)) {
            throw new AssertionError("expected text to contain <" + needle + ">");
        }
    }

    static void notContains(String text, String needle) {
        if (text != null && text.contains(needle)) {
            throw new AssertionError("did not expect text to contain <" + needle + ">");
        }
    }

    static <T extends Throwable> T expectThrows(Class<T> type, Body body) {
        try {
            body.run();
        } catch (Throwable thrown) {
            if (type.isInstance(thrown)) {
                return type.cast(thrown);
            }
            throw new AssertionError("expected " + type.getSimpleName()
                    + " but got " + thrown.getClass().getSimpleName() + ": " + thrown);
        }
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown");
    }

    static int finish() {
        System.out.println("----------------------------------------------------------------");
        System.out.println("Ran " + (passed + failures.size()) + " tests: "
                + passed + " passed, " + failures.size() + " failed");
        for (String failure : failures) {
            System.out.println("  FAILED: " + failure);
        }
        return failures.isEmpty() ? 0 : 1;
    }
}
