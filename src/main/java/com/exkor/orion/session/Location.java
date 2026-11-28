package com.exkor.orion.session;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Where Hypixel says the player is, from the /locraw reply. */
public record Location(String server, String gametype, String mode) {
    public boolean limbo() {
        return "limbo".equalsIgnoreCase(server);
    }

    public boolean skyBlock() {
        return "SKYBLOCK".equalsIgnoreCase(gametype);
    }

    /** "SkyBlock hub", "limbo", "lobby (MAIN)". */
    public String describe() {
        if (limbo()) {
            return "limbo";
        }
        if (skyBlock()) {
            return "SkyBlock " + (mode == null ? "" : mode);
        }
        return "lobby" + (gametype == null ? "" : " (" + gametype + ")");
    }

    /** A /locraw reply like {"server":"mini12A","gametype":"SKYBLOCK","mode":"hub"}, or null for any other line. */
    public static Location parse(String line) {
        if (line == null) {
            return null;
        }
        String text = line.trim();
        if (!text.startsWith("{") || !text.endsWith("}")) {
            return null;
        }
        try {
            JsonObject json = JsonParser.parseString(text).getAsJsonObject();
            if (!json.has("server")) {
                return null;
            }
            return new Location(string(json, "server"), string(json, "gametype"), string(json, "mode"));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String string(JsonObject json, String key) {
        JsonElement e = json.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }
}
