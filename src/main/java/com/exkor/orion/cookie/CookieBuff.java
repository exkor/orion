package com.exkor.orion.cookie;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Time left on the Booster Cookie buff, read from Hypixel's tab list footer ("Cookie Buff" section). */
public final class CookieBuff {
    public static final long UNKNOWN = -1;

    /** "4 days, 23 hours", "45 minutes", "3d 4h 12m 5s". */
    private static final Pattern PART = Pattern.compile("(?i)(\\d+)\\s*(years?|days?|hours?|minutes?|mins?|seconds?|secs?|[ydhms])\\b");

    private CookieBuff() {}

    /** Milliseconds left, 0 if not active, {@link #UNKNOWN} if the footer has no Cookie Buff section. */
    public static long parse(String footer) {
        if (footer == null) {
            return UNKNOWN;
        }
        int at = footer.indexOf("Cookie Buff");
        if (at < 0) {
            return UNKNOWN;
        }
        String section = section(footer.substring(at + "Cookie Buff".length()));
        if (section.toLowerCase(Locale.ROOT).contains("not active")) {
            return 0;
        }
        long ms = 0;
        Matcher m = PART.matcher(section);
        while (m.find()) {
            long n = Long.parseLong(m.group(1));
            ms += n * switch (Character.toLowerCase(m.group(2).charAt(0))) {
                case 'y' -> 365L * 86_400_000L;
                case 'd' -> 86_400_000L;
                case 'h' -> 3_600_000L;
                case 'm' -> 60_000L;
                default -> 1_000L;
            };
        }
        return ms > 0 ? ms : UNKNOWN;
    }

    /** The two lines after the heading (Hypixel puts the duration on the next line). */
    private static String section(String rest) {
        String[] lines = rest.split("\n", -1);
        StringBuilder out = new StringBuilder();
        int taken = 0;
        for (String line : lines) {
            if (line.isBlank()) {
                if (taken > 0) {
                    break;
                }
                continue;
            }
            out.append(line).append(' ');
            if (++taken == 2) {
                break;
            }
        }
        return out.toString();
    }

    /** "3d 4h", "45m", "not active", "?". */
    public static String describe(long ms) {
        if (ms == UNKNOWN) {
            return "?";
        }
        if (ms == 0) {
            return "not active";
        }
        long m = ms / 60_000L;
        long d = m / 1440, h = (m / 60) % 24, min = m % 60;
        if (d > 0) {
            return d + "d " + h + "h";
        }
        if (h > 0) {
            return h + "h " + min + "m";
        }
        return min + "m";
    }
}
