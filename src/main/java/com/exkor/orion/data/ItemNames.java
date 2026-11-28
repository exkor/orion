package com.exkor.orion.data;

import com.exkor.orion.OrionClient;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SkyBlock item id <-> display name. A bundled list (older names) is overridden by the current names from the NEU
 * repo ({@link NeuRepo}); old names stay as aliases so either one resolves.
 */
public final class ItemNames {
    private static final Map<String, String> BUNDLED = new HashMap<>();
    private static final Map<String, String> CURRENT = new HashMap<>();
    private static final Map<String, String> NAME_TO_ID = new HashMap<>();
    private static boolean loaded;
    private static final Pattern ENCHANT_ID = Pattern.compile("^ENCHANTMENT_(?:ULTIMATE_)?(.+)_(\\d+)$");

    private ItemNames() {}

    /** Lower case, symbols dropped, words sorted: "Bachelor's Rose" and "rose bachelor s" share a key. */
    public static String nameKey(String name) {
        if (name == null) {
            return "";
        }
        String[] words = name.replaceAll("[^\\p{L}\\p{N}\\s]", " ").toLowerCase(Locale.ROOT).trim().split("\\s+");
        Arrays.sort(words);
        return String.join(" ", words);
    }

    public static synchronized void load() {
        BUNDLED.clear();
        CURRENT.clear();
        NAME_TO_ID.clear();
        loaded = true;
        try (InputStream in = ItemNames.class.getResourceAsStream("/assets/orion/item-names.json")) {
            if (in == null) {
                OrionClient.LOG.warn("Bundled item names missing");
                return;
            }
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                String id = entry.getKey();
                String name = entry.getValue().getAsString();
                BUNDLED.put(id, name);
                index(name, id, false);
                if (id.startsWith("SHARD_") && !name.toLowerCase(Locale.ROOT).endsWith(" shard")) {
                    // The bundled list has shards as "Salmon"; in game they are "Salmon Shard".
                    CURRENT.put(id, name + " Shard");
                    index(name + " Shard", id, true);
                }
            }
        } catch (Exception e) {
            OrionClient.LOG.warn("Bundled item names unreadable", e);
        }
    }

    private static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    private static void index(String name, String id, boolean replace) {
        if (replace) {
            NAME_TO_ID.put(name.toLowerCase(Locale.ROOT), id);
            NAME_TO_ID.put(nameKey(name), id);
        } else {
            NAME_TO_ID.putIfAbsent(name.toLowerCase(Locale.ROOT), id);
            NAME_TO_ID.putIfAbsent(nameKey(name), id);
        }
    }

    /** Current names from the NEU repo (id -> name with colour codes). A symbol-only difference keeps the bundled one. */
    public static synchronized void setRepoNames(Map<String, String> names) {
        ensureLoaded();
        for (Map.Entry<String, String> e : names.entrySet()) {
            String clean = cleanRepoName(e.getValue());
            if (clean.isEmpty()) {
                continue;
            }
            String old = BUNDLED.get(e.getKey());
            if (old != null && nameKey(old).equals(nameKey(clean))) {
                continue;
            }
            CURRENT.put(e.getKey(), clean);
            index(clean, e.getKey(), true);
        }
    }

    /** "§fEnchanted Gold Ingot" -> "Enchanted Gold Ingot"; drops colour codes and private-use glyphs. */
    static String cleanRepoName(String raw) {
        return raw == null ? "" : raw.replaceAll("§.", "").replaceAll("\\p{Co}", "").trim().replaceAll("\\s+", " ");
    }

    /** Every name this item may show under: the current one first, then the bundled one. */
    public static synchronized List<String> aliases(String id) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        out.add(displayName(id));
        String old = BUNDLED.get(id);
        if (old != null) {
            out.add(old);
        }
        return List.copyOf(out);
    }

    public static synchronized String displayName(String id) {
        ensureLoaded();
        String current = CURRENT.get(id);
        if (current != null) {
            return current;
        }
        String bundled = BUNDLED.get(id);
        return bundled != null ? bundled : guessName(id);
    }

    /** The id for a display name, or the name upper-cased with underscores when it is unknown. */
    public static synchronized String itemId(String displayName) {
        if (displayName == null) {
            return null;
        }
        ensureLoaded();
        String id = NAME_TO_ID.get(displayName.toLowerCase(Locale.ROOT));
        if (id == null) {
            id = NAME_TO_ID.get(nameKey(displayName));
        }
        return id != null ? id : displayName.toUpperCase(Locale.ROOT).replace(' ', '_');
    }

    /**
     * A name for an id no list knows, in Hypixel's patterns: SHARD_BLACK_WIDOW -> "Black Widow Shard",
     * ENCHANTMENT_ULTIMATE_WISE_5 -> "Wise V", anything else title-cased.
     */
    public static String guessName(String id) {
        if (id.startsWith("SHARD_")) {
            return titleCase(id.substring(6)) + " Shard";
        }
        Matcher m = ENCHANT_ID.matcher(id);
        if (m.matches()) {
            return titleCase(m.group(1)) + " " + roman(Integer.parseInt(m.group(2)));
        }
        return titleCase(id);
    }

    private static String titleCase(String id) {
        StringBuilder sb = new StringBuilder();
        for (String word : id.toLowerCase(Locale.ROOT).split("_")) {
            if (!word.isEmpty()) {
                sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1)).append(' ');
            }
        }
        return sb.toString().trim();
    }

    static String roman(int n) {
        if (n <= 0 || n > 39) {
            return String.valueOf(n);
        }
        String[] tens = {"", "X", "XX", "XXX"};
        String[] ones = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX"};
        return tens[n / 10] + ones[n % 10];
    }
}
