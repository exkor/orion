package com.exkor.orion.flip;

import com.exkor.orion.data.ItemNames;

import java.util.Locale;

/** Decides on a flip from the rules and the current exposure. No Minecraft classes, so it is unit tested. */
public final class DecisionEngine {
    private DecisionEngine() {}

    /** @param purse coins in the purse, or -1 if unknown (then no flip is bought) */
    public static Decision decide(Flip flip, Rules rules, Exposure exposure, long purse, long now) {
        if (flip.target() <= 0) {
            return Decision.skip("target price not readable", 0, 0);
        }
        if (flip.price() <= 0) {
            return Decision.skip("auction details unavailable", 0, 0);
        }
        if (!flip.bin()) {
            return Decision.skip("not a BIN auction", 0, 0);
        }
        long profit = Fees.profit(flip.price(), flip.target(), rules.listingHours);
        double percent = profit * 100.0 / flip.price();

        String blocked = blacklisted(flip.itemName(), flip.tag(), rules);
        if (blocked != null) {
            return Decision.skip("blacklisted (" + blocked + ")", profit, percent);
        }
        if (flip.price() > rules.maxPrice) {
            return Decision.skip("price " + coins(flip.price()) + " > max " + coins(rules.maxPrice), profit, percent);
        }
        if (flip.volume() < 0) {
            return Decision.skip("sales per day unknown", profit, percent);
        }
        if (flip.volume() < rules.minVolume) {
            return Decision.skip(String.format(Locale.US, "%.1f sales/day < %.1f", flip.volume(), rules.minVolume), profit, percent);
        }
        if (profit < rules.minProfit) {
            return Decision.skip("profit " + coins(profit) + " < " + coins(rules.minProfit), profit, percent);
        }
        if (percent < rules.minProfitPercent) {
            return Decision.skip(String.format(Locale.US, "profit %.1f%% < %.1f%%", percent, rules.minProfitPercent), profit, percent);
        }
        if (purse < 0) {
            return Decision.skip("purse unknown", profit, percent);
        }
        if (flip.price() > purse) {
            return Decision.skip("not enough coins (" + coins(purse) + ")", profit, percent);
        }
        if (exposure.lossToday(now) >= rules.dailyLossLimit) {
            return Decision.skip("daily loss limit reached", profit, percent);
        }
        if (exposure.buysInLastHour(now) >= rules.maxBuysPerHour) {
            return Decision.skip(rules.maxBuysPerHour + " buys in the last hour", profit, percent);
        }
        if (exposure.openListings() >= rules.maxOpenListings) {
            return Decision.skip("all " + rules.maxOpenListings + " listing slots used", profit, percent);
        }
        if (exposure.coinsTiedUp() + flip.price() > rules.maxCoinsTiedUp) {
            return Decision.skip("would tie up more than " + coins(rules.maxCoinsTiedUp), profit, percent);
        }
        return new Decision(true, String.format(Locale.US, "+%s after fees (%.1f%%)", coins(profit), percent), profit, percent);
    }

    private static String blacklisted(String name, String tag, Rules rules) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String part : rules.blacklistNames) {
            if (!part.isBlank() && lower.contains(part.toLowerCase(Locale.ROOT))) {
                return part;
            }
        }
        if (!rules.blacklistTags.isEmpty()) {
            String id = tag != null ? tag : ItemNames.itemId(baseName(name));
            for (String blocked : rules.blacklistTags) {
                if (blocked.equalsIgnoreCase(id)) {
                    return blocked;
                }
            }
        }
        return null;
    }

    /** "[Lvl 100] Golden Dragon ✪✪" -> "Golden Dragon". */
    static String baseName(String name) {
        return name.replaceAll("^\\[Lvl \\d+]\\s*", "").replaceAll("[^\\p{L}\\p{N}' -]", "").trim();
    }

    /** 1234 -> "1.2K", 2500000 -> "2.5M". */
    public static String coins(long n) {
        double abs = Math.abs((double) n);
        String sign = n < 0 ? "-" : "";
        if (abs >= 1e9) return sign + String.format(Locale.US, "%.2fB", abs / 1e9);
        if (abs >= 1e6) return sign + String.format(Locale.US, "%.1fM", abs / 1e6);
        if (abs >= 1e3) return sign + String.format(Locale.US, "%.1fK", abs / 1e3);
        return sign + (long) abs;
    }
}
