package com.exkor.orion.buy;

import com.exkor.orion.flip.FlipParser;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reading Hypixel's auction menus and chat lines; no Minecraft classes, so it is unit tested. */
public final class AuctionMenu {
    public static final String BIN_VIEW = "BIN Auction View";
    public static final String CONFIRM = "Confirm Purchase";
    public static final String BUY_BUTTON = "Buy Item Right Now";

    public enum Outcome { BOUGHT, LOST, OTHER }

    /** "Buy it now:" on a running auction, "Sold for:" once it sold (Manage Auctions), "Price:"/"Cost:" in buy menus. */
    private static final Pattern PRICE = Pattern.compile("(?i)^(?:price|buy it now|sold for|cost)\\s*:\\s*([\\d,]+(?:\\.\\d+)?)\\s*coins");
    private static final Pattern PURCHASED = Pattern.compile("^You purchased (.+?) for ([\\d,]+(?:\\.\\d+)?) coins!?$");

    private AuctionMenu() {}

    /** "Price: 1,500,000 coins" (also "Buy it now:" / "Cost:") from lore lines; -1 if none. */
    public static long price(List<String> lore) {
        for (String line : lore) {
            Matcher m = PRICE.matcher(line.trim());
            if (m.find()) {
                return FlipParser.coins(m.group(1));
            }
        }
        return -1;
    }

    /** The buy button's lore says the auction can't be bought any more. */
    public static boolean unavailable(List<String> lore) {
        for (String line : lore) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("sold to") || l.contains("someone else") || l.contains("no longer available")
                    || l.contains("auction ended") || l.contains("auction has ended") || l.contains("collect auction")) {
                return true;
            }
        }
        return false;
    }

    /** The buy button is still in its grace period ("Can be bought in 3s"). */
    public static boolean coolingDown(List<String> lore) {
        for (String line : lore) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("can be bought in") || l.contains("can buy in") || l.contains("available in")) {
                return true;
            }
        }
        return false;
    }

    public static Outcome classify(String plain) {
        if (plain == null || plain.length() > 200) {
            return Outcome.OTHER;
        }
        if (PURCHASED.matcher(plain).matches()) {
            return Outcome.BOUGHT;
        }
        String l = plain.toLowerCase(Locale.ROOT);
        if (l.startsWith("this auction wasn't found") || l.startsWith("there was an error with the auction house")
                || (l.startsWith("escrow refunded") && l.contains("bin auction buy"))
                || l.startsWith("you cannot afford this") || l.startsWith("you don't have enough coins")) {
            return Outcome.LOST;
        }
        return Outcome.OTHER;
    }

    /** Coins paid from "You purchased X for N coins!", or -1. */
    public static long paid(String plain) {
        Matcher m = PURCHASED.matcher(plain);
        return m.matches() ? FlipParser.coins(m.group(2)) : -1;
    }
}
