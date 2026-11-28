package com.exkor.orion.flip;

/** What the bot already has at stake; the decision engine's limits are checked against it. */
public interface Exposure {
    int buysInLastHour(long now);

    int openListings();

    long coinsTiedUp();

    long lossToday(long now);
}
