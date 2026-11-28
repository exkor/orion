package com.exkor.orion.sell;

import com.exkor.orion.flip.FlipParser;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Hypixel's chat lines for claiming, listing, cancelling and collecting. */
public final class SellChat {
    public enum Kind { CLAIMED, STARTED, CANCELLED, COLLECTED_COINS, SLOT_BUSY, CLAIM_COOLDOWN, OTHER }

    public record Line(Kind kind, long coins, String item) {}

    private static final Pattern CLAIMED = Pattern.compile("^You claimed (.+?) from (?:\\[[^\\]]+] )?[A-Za-z0-9_]+'s auction!?$");
    private static final Pattern STARTED = Pattern.compile("^(?:BIN )?Auction started for (.+?)!?$");
    private static final Pattern CANCELLED = Pattern.compile("^You cancell?ed your auction for (.+?)!?$");
    private static final Pattern COLLECTED = Pattern.compile("^You collected ([\\d,]+) coins? from selling (.+?) to .+ in an auction!?$");

    private SellChat() {}

    public static Line classify(String plain) {
        if (plain == null || plain.length() > 250) {
            return new Line(Kind.OTHER, 0, null);
        }
        Matcher m;
        if ((m = COLLECTED.matcher(plain)).matches()) {
            return new Line(Kind.COLLECTED_COINS, FlipParser.coins(m.group(1)), m.group(2));
        }
        if ((m = CLAIMED.matcher(plain)).matches()) {
            return new Line(Kind.CLAIMED, 0, m.group(1));
        }
        if ((m = STARTED.matcher(plain)).matches()) {
            return new Line(Kind.STARTED, 0, m.group(1));
        }
        if ((m = CANCELLED.matcher(plain)).matches()) {
            return new Line(Kind.CANCELLED, 0, m.group(1));
        }
        String l = plain.toLowerCase(Locale.ROOT);
        if (l.startsWith("you already have an item in the auction slot")) {
            return new Line(Kind.SLOT_BUSY, 0, null);
        }
        if (l.startsWith("claiming this auction is on cooldown")) {
            return new Line(Kind.CLAIM_COOLDOWN, 0, null);
        }
        return new Line(Kind.OTHER, 0, null);
    }
}
