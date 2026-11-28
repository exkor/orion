package com.exkor.orion.flip;

import java.util.ArrayDeque;

/**
 * Exposure in practice mode: counts the buys it would have made, so the hourly limit behaves like live.
 * Listings, tied-up coins and losses come from the ledger once the bot sells (phase 4); until then they are 0.
 */
public final class PracticeExposure implements Exposure {
    private static final long HOUR_MS = 3_600_000L;
    private final ArrayDeque<Long> buys = new ArrayDeque<>();

    public synchronized void recordBuy(long now) {
        buys.addLast(now);
    }

    @Override
    public synchronized int buysInLastHour(long now) {
        while (!buys.isEmpty() && now - buys.peekFirst() >= HOUR_MS) {
            buys.removeFirst();
        }
        return buys.size();
    }

    @Override
    public int openListings() {
        return 0;
    }

    @Override
    public long coinsTiedUp() {
        return 0;
    }

    @Override
    public long lossToday(long now) {
        return 0;
    }
}
