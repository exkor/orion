package com.exkor.orion.cookie;

/** Booster Cookie upkeep; part of config.json ("cookie"). */
public final class CookieSettings {
    /** Buy and eat a cookie from the Bazaar when the buff runs low. Off until switched on in the app. */
    public boolean autoBuy = false;
    /** Buy when less than this is left. Time left over is not lost: cookies stack. */
    public int buyBelowHours = 24;
    /** Never pay more than this for one cookie. */
    public long maxPrice = 16_000_000;
    /** At most this many cookies per 24 hours, whatever happens. */
    public int maxPerDay = 2;
}
