package com.exkor.orion;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Recent bot events for the app's log, also written to the game log. {@code topic} ("buy", "sale") marks entries the
 * desktop app notifies about, so it never has to match on wording.
 */
public final class EventLog {
    public enum Level { INFO, WARN, ERROR }

    public record Entry(long id, long time, Level level, String text, String topic) {}

    private static final int MAX = 300;
    private static final ArrayDeque<Entry> ENTRIES = new ArrayDeque<>();
    /** Starts at the clock so ids keep growing across restarts and the app's "after" cursor stays valid. */
    private static long nextId = System.currentTimeMillis();

    private EventLog() {}

    public static void info(String text) {
        add(Level.INFO, text, null);
    }

    public static void warn(String text) {
        add(Level.WARN, text, null);
    }

    /** A warning with a topic for notifications ("buy", "sale"). */
    public static void warn(String text, String topic) {
        add(Level.WARN, text, topic);
    }

    public static void error(String text) {
        add(Level.ERROR, text, null);
        com.exkor.orion.alert.Alerts.send(com.exkor.orion.alert.Alerts.Topic.ERROR, "⚠ " + text);
    }

    private static synchronized void add(Level level, String text, String topic) {
        switch (level) {
            case INFO -> OrionClient.LOG.info(text);
            case WARN -> OrionClient.LOG.warn(text);
            case ERROR -> OrionClient.LOG.error(text);
        }
        ENTRIES.addLast(new Entry(nextId++, System.currentTimeMillis(), level, text, topic));
        while (ENTRIES.size() > MAX) {
            ENTRIES.removeFirst();
        }
    }

    /** Entries with an id above {@code afterId}, oldest first. */
    public static synchronized List<Entry> after(long afterId) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : ENTRIES) {
            if (e.id() > afterId) {
                out.add(e);
            }
        }
        return out;
    }
}
