package com.exkor.orion.sell;

import com.exkor.orion.flip.Fees;

/** List prices: Coflnet's target, lower with each relist, never below break-even. */
public final class Pricing {
    private Pricing() {}

    /**
     * The lowest price at which selling still returns {@code cost + feesPaid} after this listing's fees and the claim
     * tax, i.e. profit >= 0.
     */
    public static long breakEven(long cost, long feesPaid, int listingHours) {
        long need = cost + feesPaid;
        long p = Math.max(1, need);
        for (int i = 0; i < 64; i++) {
            long left = p - Fees.listingFee(p) - Fees.durationFee(listingHours) - Fees.claimTax(p);
            if (left >= need) {
                return p;
            }
            p += Math.max(1, need - left);
        }
        return p;
    }

    /** Price for the next listing of an item already listed {@code relists} times before. */
    public static long listPrice(long target, long cost, long feesPaid, int relists, SellingSettings s, int listingHours) {
        int steps = Math.min(Math.max(0, relists), s.maxRelists);
        long wanted = Math.round(target * (1 - steps * s.relistStepPercent / 100.0));
        return Math.max(wanted, breakEven(cost, feesPaid, listingHours));
    }

    /** "2 Days", "24 Hours", "1 Hour": the duration button label for a listing length. */
    public static String durationLabel(int hours) {
        if (hours >= 48 && hours % 24 == 0) {
            return (hours / 24) + " Days";
        }
        return hours == 1 ? "1 Hour" : hours + " Hours";
    }
}
