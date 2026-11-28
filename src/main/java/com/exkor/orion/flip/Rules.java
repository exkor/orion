package com.exkor.orion.flip;

import java.util.ArrayList;
import java.util.List;

/** Buy filters and money limits; part of config.json ("rules"). */
public final class Rules {
    public long minProfit = 1_000_000;
    public double minProfitPercent = 5;
    public long maxPrice = 50_000_000;
    /** Sales per day reported by the flip source. */
    public double minVolume = 2;
    public int maxBuysPerHour = 10;
    public int maxOpenListings = 14;
    public long maxCoinsTiedUp = 200_000_000;
    public long dailyLossLimit = 20_000_000;
    public int listingHours = 48;
    /** SkyBlock ids never to buy, e.g. "HYPERION". */
    public List<String> blacklistTags = new ArrayList<>();
    /** Never buy items whose name contains one of these (any case). */
    public List<String> blacklistNames = new ArrayList<>();

    /** Replaces nulls from a hand-edited config.json. */
    public Rules normalized() {
        if (blacklistTags == null) {
            blacklistTags = new ArrayList<>();
        }
        if (blacklistNames == null) {
            blacklistNames = new ArrayList<>();
        }
        blacklistTags.removeIf(s -> s == null);
        blacklistNames.removeIf(s -> s == null);
        return this;
    }
}
