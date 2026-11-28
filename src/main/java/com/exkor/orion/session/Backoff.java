package com.exkor.orion.session;

/** Growing waits between reconnects: 30 s, 1, 2, 4, 8 min, then 15 min each. */
public final class Backoff {
    private static final long BASE_MS = 30_000L;
    private static final long MAX_MS = 15 * 60_000L;

    private int failures;

    public int failures() {
        return failures;
    }

    /** Records a failure and returns the wait before the next attempt. */
    public long fail() {
        failures++;
        return delay(failures);
    }

    public void reset() {
        failures = 0;
    }

    static long delay(int failures) {
        if (failures <= 0) {
            return 0;
        }
        int shift = Math.min(failures - 1, 10);
        return Math.min(MAX_MS, BASE_MS << shift);
    }
}
