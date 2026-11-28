package com.exkor.orion.buy;

/** Buyer limits; part of config.json ("buying"). Live buying itself is switched with practiceMode. */
public final class BuyingSettings {
    /** In live mode, never pay more than this for one auction (on top of rules.maxPrice). Raise it once buys work. */
    public long liveMaxPrice = 5_000_000;
    /** Flips older than this are not opened: the auction is most likely gone. */
    public int maxFlipAgeSeconds = 60;
}
