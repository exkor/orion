package com.exkor.orion.ui;

/** Text for the next sign editor that opens (e.g. a BIN price); filled in by the sign mixin. */
public final class SignInput {
    private static final long DEFAULT_CLOSE_DELAY_MS = 200L;

    private static volatile String pendingText;
    private static volatile long pendingAt;
    private static volatile long pendingCloseDelayMs = DEFAULT_CLOSE_DELAY_MS;

    private SignInput() {}

    public static void set(String text) {
        set(text, DEFAULT_CLOSE_DELAY_MS);
    }

    public static void set(String text, long closeDelayMs) {
        pendingAt = System.currentTimeMillis();
        pendingCloseDelayMs = Math.max(100L, closeDelayMs);
        pendingText = text; // last: a reader that sees the text also sees its time
    }

    /** The pending text if it was set within {@code maxAgeMs}; clears it either way. */
    public static String takeIfFresh(long maxAgeMs) {
        String text = pendingText;
        pendingText = null;
        if (text == null || System.currentTimeMillis() - pendingAt > maxAgeMs) {
            return null;
        }
        return text;
    }

    public static long closeDelayMs() {
        return pendingCloseDelayMs;
    }

    public static void clear() {
        pendingText = null;
        pendingCloseDelayMs = DEFAULT_CLOSE_DELAY_MS;
    }
}
