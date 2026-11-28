package com.exkor.orion.flip;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Coflnet's raw flip message: {"id", "target", "finder", "auction": {"startingBid", "tag", "itemName", ...},
 * "messages": [...]}. The library's FlipData drops everything but id and messages, so it is read here directly.
 */
public final class CoflnetFlips {
    private CoflnetFlips() {}

    /** The flip, or null if the message has no auction id. Price is -1 when the message carries no auction. */
    public static Flip parse(String json, long now) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject()) {
            return null;
        }
        JsonObject o = root.getAsJsonObject();
        String id = Json.string(o, "id");
        if (id == null) {
            return null;
        }
        String text = messageText(o);
        Flip fromText = FlipParser.parse(id, text, now);

        long target = Json.number(o, "target", fromText.target());
        double volume = Json.decimal(o, "volume", fromText.volume());
        String finder = Json.string(o, "finder");
        String source = finder == null ? "coflnet" : "coflnet " + finder.toLowerCase(Locale.ROOT);
        Flip flip = new Flip(id, fromText.itemName(), null, -1, false, target, volume, now, source, fromText.text());

        JsonElement auction = o.get("auction");
        if (auction != null && auction.isJsonObject()) {
            JsonObject a = auction.getAsJsonObject();
            long price = Json.number(a, "startingBid", -1);
            if (price > 0) {
                String name = Json.string(a, "itemName");
                // Coflnet sends only BIN flips with onlyBin (which Orion sets); "bin" is checked when present.
                boolean bin = Json.bool(a, "bin", true);
                flip = flip.withAuction(name == null ? flip.itemName() : FlipParser.strip(name), Json.string(a, "tag"), price, bin);
            }
        }
        return flip;
    }

    /** Top-level and auction field names, to see what Coflnet sends. */
    public static Set<String> fieldNames(String json) {
        Set<String> names = new TreeSet<>();
        JsonElement root = JsonParser.parseString(json);
        if (root.isJsonObject()) {
            for (String key : root.getAsJsonObject().keySet()) {
                names.add(key);
                JsonElement value = root.getAsJsonObject().get(key);
                if (key.equals("auction") && value.isJsonObject()) {
                    value.getAsJsonObject().keySet().forEach(k -> names.add("auction." + k));
                }
            }
        }
        return names;
    }

    private static String messageText(JsonObject o) {
        StringBuilder text = new StringBuilder();
        JsonElement messages = o.get("messages");
        if (messages != null && messages.isJsonArray()) {
            for (JsonElement part : (JsonArray) messages) {
                if (part.isJsonObject()) {
                    String t = Json.string(part.getAsJsonObject(), "text");
                    if (t != null) {
                        text.append(t);
                    }
                }
            }
        }
        return text.toString();
    }
}
