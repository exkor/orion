package com.exkor.orion.flip;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Lenient field reads: a missing, null, non-primitive or malformed value gives the fallback. */
final class Json {
    private Json() {}

    static String string(JsonObject o, String key) {
        JsonElement e = primitive(o, key);
        return e == null ? null : e.getAsString();
    }

    static long number(JsonObject o, String key, long fallback) {
        JsonElement e = primitive(o, key);
        if (e == null) {
            return fallback;
        }
        try {
            return Math.round(e.getAsDouble());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    static double decimal(JsonObject o, String key, double fallback) {
        JsonElement e = primitive(o, key);
        if (e == null) {
            return fallback;
        }
        try {
            return e.getAsDouble();
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    static boolean bool(JsonObject o, String key, boolean fallback) {
        JsonElement e = primitive(o, key);
        return e == null ? fallback : e.getAsBoolean();
    }

    private static JsonElement primitive(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || !e.isJsonPrimitive() ? null : e;
    }
}
