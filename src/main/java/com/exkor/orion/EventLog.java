package com.exkor.orion;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Recent bot events for the app's log, also written to the game log. */
public final class EventLog {
    public enum Level { INFO, WARN, ERROR }

    public record Entry(long id, long time, Level level, String text) {}

    private static final int MAX = 300;
    private static final ArrayDeque<Entry> ENTRIES = new ArrayDeque<>();
    /** Starts at the clock so ids keep growing across restarts and the app's "after" cursor stays valid. */
    private static long nextId = System.currentTimeMillis();

    private EventLog() {}

    public static void info(String text) {
        add(Level.INFO, text);
    }

    public static void warn(String text) {
        add(Level.WARN, text);
    }

    public static void error(String text) {
        add(Level.ERROR, text);
        com.exkor.orion.alert.Alerts.send(com.exkor.orion.alert.Alerts.Topic.ERROR, "⚠ " + text);
    }

    private static synchronized void add(Level level, String text) {
        switch (level) {
            case INFO -> OrionClient.LOG.info(text);
            case WARN -> OrionClient.LOG.warn(text);
            case ERROR -> OrionClient.LOG.error(text);
        }
        ENTRIES.addLast(new Entry(nextId++, System.currentTimeMillis(), level, text));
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
