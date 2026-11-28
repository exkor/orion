package com.exkor.orion.flip;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Recent flips with their decisions, for the app's live feed. */
public final class FlipFeed {
    public record Entry(long id, Flip flip, Decision decision) {}

    private static final int MAX = 200;
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    /** Starts at the clock so ids keep growing across restarts. */
    private long nextId = System.currentTimeMillis();
    private long seen;
    private long wouldBuy;

    public synchronized Entry add(Flip flip, Decision decision) {
        Entry entry = new Entry(nextId++, flip, decision);
        entries.addLast(entry);
        while (entries.size() > MAX) {
            entries.removeFirst();
        }
        seen++;
        if (decision.buy()) {
            wouldBuy++;
        }
        return entry;
    }

    public synchronized List<Entry> after(long afterId) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.id() > afterId) {
                out.add(e);
            }
        }
        return out;
    }

    public synchronized long seen() {
        return seen;
    }

    public synchronized long wouldBuy() {
        return wouldBuy;
    }
}
