package com.exkor.orion.api;

import com.exkor.orion.OrionConfig;
import com.exkor.orion.alert.Alerts;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The settings the app may change, with their allowed ranges. A change is checked completely before anything is
 * applied: one bad value rejects the whole save.
 */
public final class Settings {
    private record Range(double min, double max) {}

    private static final Gson GSON = new Gson();
    private static final Map<String, Range> RANGES = new LinkedHashMap<>();
    private static final int MAX_LIST = 100;

    static {
        RANGES.put("rules.minProfit", new Range(0, 1e10));
        RANGES.put("rules.minProfitPercent", new Range(0, 1000));
        RANGES.put("rules.maxPrice", new Range(1, 1e11));
        RANGES.put("rules.minVolume", new Range(0, 10_000));
        RANGES.put("rules.maxBuysPerHour", new Range(0, 600));
        RANGES.put("rules.maxOpenListings", new Range(1, 30));
        RANGES.put("rules.maxCoinsTiedUp", new Range(0, 1e12));
        RANGES.put("rules.dailyLossLimit", new Range(0, 1e12));
        RANGES.put("rules.listingHours", new Range(1, 48));
        RANGES.put("buying.liveMaxPrice", new Range(0, 1e11));
        RANGES.put("buying.maxFlipAgeSeconds", new Range(1, 600));
        RANGES.put("selling.relistAfterHours", new Range(1, 336));
        RANGES.put("selling.relistStepPercent", new Range(0, 50));
        RANGES.put("selling.maxRelists", new Range(0, 20));
        RANGES.put("selling.checkMinutes", new Range(1, 120));
        RANGES.put("cookie.buyBelowHours", new Range(1, 240));
        RANGES.put("cookie.maxPrice", new Range(0, 1e9));
        RANGES.put("cookie.maxPerDay", new Range(1, 5));
    }

    private static final List<Integer> LISTING_HOURS = List.of(1, 6, 12, 24, 48);

    private Settings() {}

    /** The editable sections as JSON; the webhook URL is never sent back, only whether one is set. */
    public static JsonObject read(OrionConfig config) {
        JsonObject out = new JsonObject();
        out.add("rules", GSON.toJsonTree(config.rules));
        out.add("buying", GSON.toJsonTree(config.buying));
        out.add("selling", GSON.toJsonTree(config.selling));
        out.add("cookie", GSON.toJsonTree(config.cookie));
        JsonObject alerts = GSON.toJsonTree(config.alerts).getAsJsonObject();
        alerts.remove("webhookUrl");
        alerts.addProperty("webhookSet", config.alerts.webhookUrl != null && !config.alerts.webhookUrl.isEmpty());
        out.add("alerts", alerts);
        return out;
    }

    /** Checks and applies a change ({"rules": {"minProfit": 2000000}, ...}); returns the problems, empty if applied. */
    public static synchronized List<String> apply(OrionConfig config, JsonObject patch) {
        Map<String, Object> sections = Map.of("rules", config.rules, "buying", config.buying, "selling", config.selling,
                "cookie", config.cookie, "alerts", config.alerts);
        List<String> errors = new ArrayList<>();
        List<Runnable> changes = new ArrayList<>();
        for (Map.Entry<String, JsonElement> section : patch.entrySet()) {
            Object target = sections.get(section.getKey());
            if (target == null || !section.getValue().isJsonObject()) {
                errors.add("unknown section '" + section.getKey() + "'");
                continue;
            }
            for (Map.Entry<String, JsonElement> e : section.getValue().getAsJsonObject().entrySet()) {
                String key = section.getKey() + "." + e.getKey();
                try {
                    Field field = target.getClass().getField(e.getKey());
                    Object value = value(key, field.getType(), e.getValue());
                    changes.add(() -> set(field, target, value));
                } catch (NoSuchFieldException ex) {
                    if (!key.equals("alerts.webhookSet")) {
                        errors.add("unknown setting '" + key + "'");
                    }
                } catch (IllegalArgumentException ex) {
                    errors.add(key + ": " + ex.getMessage());
                } catch (RuntimeException ex) {
                    errors.add(key + ": has the wrong type");
                }
            }
        }
        if (!errors.isEmpty()) {
            return errors;
        }
        changes.forEach(Runnable::run);
        return errors;
    }

    private static Object value(String key, Class<?> type, JsonElement json) {
        if (type == boolean.class) {
            if (!json.isJsonPrimitive() || !json.getAsJsonPrimitive().isBoolean()) {
                throw new IllegalArgumentException("must be true or false");
            }
            return json.getAsBoolean();
        }
        if (type == String.class) {
            if (!json.isJsonNull() && !(json.isJsonPrimitive() && json.getAsJsonPrimitive().isString())) {
                throw new IllegalArgumentException("must be text");
            }
            String s = json.isJsonNull() ? "" : json.getAsString().trim();
            if (key.equals("alerts.webhookUrl") && !Alerts.validWebhook(s)) {
                throw new IllegalArgumentException("must be a https://discord.com/api/webhooks/... URL (or empty)");
            }
            return s;
        }
        if (type == List.class) {
            if (!json.isJsonArray() || json.getAsJsonArray().size() > MAX_LIST) {
                throw new IllegalArgumentException("must be a list of up to " + MAX_LIST + " words");
            }
            List<String> list = new ArrayList<>();
            for (JsonElement item : (JsonArray) json) {
                if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException("entries must be text");
                }
                String s = item.getAsString().trim();
                if (s.isEmpty() || s.length() > 64) {
                    throw new IllegalArgumentException("entries must be 1-64 characters");
                }
                list.add(s);
            }
            return list;
        }
        if (!json.isJsonPrimitive() || !json.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("must be a number");
        }
        double n = json.getAsDouble();
        if ((type == int.class || type == long.class) && n != Math.rint(n)) {
            throw new IllegalArgumentException("must be a whole number");
        }
        Range range = RANGES.get(key);
        if (range == null || Double.isNaN(n) || n < range.min() || n > range.max()) {
            throw new IllegalArgumentException(range == null ? "cannot be changed here"
                    : "must be between " + fmt(range.min()) + " and " + fmt(range.max()));
        }
        if (key.equals("rules.listingHours") && !LISTING_HOURS.contains((int) n)) {
            throw new IllegalArgumentException("must be one of " + LISTING_HOURS);
        }
        if (type == long.class) {
            return Math.round(n);
        }
        if (type == int.class) {
            return (int) Math.round(n);
        }
        if (type == double.class) {
            return n;
        }
        throw new IllegalArgumentException("cannot be changed here");
    }

    private static void set(Field field, Object target, Object value) {
        try {
            field.set(target, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String fmt(double d) {
        return d == Math.floor(d) && Math.abs(d) < 1e15 ? String.valueOf((long) d) : String.valueOf(d);
    }
}
