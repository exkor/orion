package com.exkor.orion.flip;

/**
 * Auction house costs of reselling as BIN. To verify in game (or with /cofl ahtax) before live selling:
 * listing fee 1% below 10M, 2% below 100M, 2.5% from 100M; duration fee by listing length; 1% tax on claims above 1M.
 */
public final class Fees {
    private static final long[][] DURATION_FEES = {{1, 20}, {6, 45}, {12, 100}, {24, 350}, {48, 1_200}};

    private Fees() {}

    public static long listingFee(long price) {
        double rate = price < 10_000_000L ? 0.01 : price < 100_000_000L ? 0.02 : 0.025;
        return Math.round(price * rate);
    }

    /** The fee for the shortest listing length of at least {@code hours}. */
    public static long durationFee(int hours) {
        for (long[] row : DURATION_FEES) {
            if (hours <= row[0]) {
                return row[1];
            }
        }
        return DURATION_FEES[DURATION_FEES.length - 1][1];
    }

    public static long claimTax(long price) {
        return price > 1_000_000L ? Math.round(price * 0.01) : 0;
    }

    /** What selling at {@code sellPrice} leaves after buying at {@code buyPrice} and all fees. */
    public static long profit(long buyPrice, long sellPrice, int listingHours) {
        return sellPrice - buyPrice - listingFee(sellPrice) - durationFee(listingHours) - claimTax(sellPrice);
    }
}
