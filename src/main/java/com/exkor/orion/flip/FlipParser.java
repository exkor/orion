package com.exkor.orion.flip;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the target price and sales volume from Coflnet's flip line. Its default format is
 * "(FLIP) FLIP: Hyperion +38M -> 650M Volume: 1.2": the number before the arrow is the profit (or the cost, depending
 * on the user's settings), so the buy price is never taken from here but from the auction itself.
 */
public final class FlipParser {
    private static final String COINS = "(\\d[\\d,]*(?:\\.\\d+)?\\s*[kKmMbB]?)";
    private static final Pattern ARROW = Pattern.compile(COINS + "\\s*(?:->|→|➜|=>)\\s*" + COINS);
    private static final Pattern VOLUME = Pattern.compile("(?i)\\bvol(?:ume)?\\s*:?\\s*(\\d+(?:\\.\\d+)?)");
    private static final Pattern PREFIX = Pattern.compile("(?i)^.*?\\b(?:flip|snipe|msnipe|user|ai|stonks)\\s*:\\s*");

    private FlipParser() {}

    /** A flip without auction data yet (price -1): name as shown, target and volume from the text. */
    public static Flip parse(String auctionId, String rawText, long now) {
        String text = strip(rawText);
        Matcher arrow = ARROW.matcher(text);
        long target = -1;
        double volume = -1;
        String name = PREFIX.matcher(text).replaceFirst("");
        if (arrow.find()) {
            target = coins(arrow.group(2));
            name = PREFIX.matcher(text.substring(0, arrow.start())).replaceFirst("");
            Matcher vol = VOLUME.matcher(text.substring(arrow.end()));
            if (vol.find()) {
                volume = Double.parseDouble(vol.group(1));
            }
        }
        name = name.replaceAll("[\\s+\\-]+$", "").trim();
        if (name.length() > 60) {
            name = name.substring(0, 60);
        }
        return new Flip(auctionId, name, null, -1, false, target, volume, now, "coflnet", text);
    }

    /** "12.5M" -> 12500000, "950k" -> 950000, "1,234,567" -> 1234567; -1 if unreadable. */
    public static long coins(String raw) {
        if (raw == null) {
            return -1;
        }
        String s = raw.replace(",", "").replace(" ", "").toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return -1;
        }
        double factor = switch (s.charAt(s.length() - 1)) {
            case 'k' -> 1e3;
            case 'm' -> 1e6;
            case 'b' -> 1e9;
            default -> 1;
        };
        if (factor != 1) {
            s = s.substring(0, s.length() - 1);
        }
        try {
            return Math.round(Double.parseDouble(s) * factor);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Colour codes and line breaks removed, spaces collapsed. */
    static String strip(String raw) {
        return raw == null ? "" : raw.replaceAll("§.", "").replaceAll("\\s+", " ").trim();
    }
}
