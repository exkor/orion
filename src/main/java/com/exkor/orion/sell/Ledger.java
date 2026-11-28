package com.exkor.orion.sell;

import com.exkor.orion.OrionClient;
import com.exkor.orion.flip.Exposure;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Every bought item from purchase to collected coins, kept in config/orion/ledger.json. Profit counts only for
 * collected items with a known cost. Also the live exposure for the decision engine.
 */
public final class Ledger implements Exposure {
    /** GONE: not found any more (never won, or handled by hand); kept for the record, not counted as tied up. */
    public enum State { BOUGHT, CLAIMED, LISTED, COLLECTED, GONE }

    public static final class Item {
        public String auctionId;
        public String name;
        public String tag;
        public long cost;
        public long target;
        public long boughtAt;
        public State state = State.BOUGHT;
        /** Listing and duration fees paid so far, over all listings. */
        public long fees;
        public int listings;
        public long listPrice;
        public long listedAt;
        public long collected;
        public long collectedAt;
        public String note = "";
        /** Failed seller attempts in a row; reset on success. */
        public int failures;

        public boolean done() {
            return state == State.COLLECTED || state == State.GONE;
        }

        /** Coins collected minus cost and fees; only for collected items with a known cost. */
        public Long profit() {
            return state == State.COLLECTED && cost > 0 ? collected - cost - fees : null;
        }
    }

    public record Totals(long profitToday, long profitTotal, int sold, long tiedUp, int open, int listed) {}

    /** An entry of phase 3's purchases.json. */
    private record Purchase(long time, String auctionId, String item, String tag, long price, long target) {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final long HOUR_MS = 3_600_000L;

    private final Path file;
    private final List<Item> items = new ArrayList<>();

    public Ledger(Path file) {
        this.file = file;
        try {
            if (Files.exists(file)) {
                List<Item> read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<List<Item>>() {}.getType());
                if (read != null) {
                    items.addAll(read);
                }
            } else {
                importPurchases(file.resolveSibling("purchases.json"));
            }
        } catch (Exception e) {
            OrionClient.LOG.error("ledger.json unreadable; limits start from zero", e);
        }
    }

    /** purchases.json from phase 3: each entry becomes a bought item. */
    private void importPurchases(Path old) throws Exception {
        if (!Files.exists(old)) {
            return;
        }
        List<Purchase> read = GSON.fromJson(Files.readString(old, StandardCharsets.UTF_8), new TypeToken<List<Purchase>>() {}.getType());
        if (read == null) {
            return;
        }
        for (Purchase p : read) {
            Item i = new Item();
            i.auctionId = p.auctionId();
            i.name = p.item();
            i.tag = p.tag();
            i.cost = p.price();
            i.target = p.target();
            i.boughtAt = p.time();
            items.add(i);
        }
        save();
        OrionClient.LOG.info("Imported {} purchases into the ledger", read.size());
    }

    public synchronized Item bought(String auctionId, String name, String tag, long cost, long target, long now) {
        Item i = new Item();
        i.auctionId = auctionId;
        i.name = name;
        i.tag = tag;
        i.cost = cost;
        i.target = target;
        i.boughtAt = now;
        items.add(i);
        save();
        return i;
    }

    /** Changes an item and saves the ledger. */
    public synchronized void update(Item item, Consumer<Item> change) {
        change.accept(item);
        save();
    }

    public synchronized Item first(Predicate<Item> filter) {
        for (Item i : items) {
            if (filter.test(i)) {
                return i;
            }
        }
        return null;
    }

    public synchronized List<Item> all() {
        return List.copyOf(items);
    }

    public synchronized int count(State state) {
        int n = 0;
        for (Item i : items) {
            if (i.state == state) {
                n++;
            }
        }
        return n;
    }

    public synchronized Totals totals(long now) {
        LocalDate today = LocalDate.ofInstant(java.time.Instant.ofEpochMilli(now), ZoneId.systemDefault());
        long day = 0, total = 0, tied = 0;
        int sold = 0, open = 0, listed = 0;
        for (Item i : items) {
            Long p = i.profit();
            if (p != null) {
                total += p;
                sold++;
                if (LocalDate.ofInstant(java.time.Instant.ofEpochMilli(i.collectedAt), ZoneId.systemDefault()).equals(today)) {
                    day += p;
                }
            }
            if (!i.done()) {
                tied += i.cost;
                open++;
            }
            if (i.state == State.LISTED) {
                listed++;
            }
        }
        return new Totals(day, total, sold, tied, open, listed);
    }

    @Override
    public synchronized int buysInLastHour(long now) {
        int n = 0;
        for (Item i : items) {
            if (now - i.boughtAt < HOUR_MS) {
                n++;
            }
        }
        return n;
    }

    @Override
    public synchronized int openListings() {
        return count(State.LISTED);
    }

    @Override
    public synchronized long coinsTiedUp() {
        return totals(System.currentTimeMillis()).tiedUp();
    }

    @Override
    public synchronized long lossToday(long now) {
        long day = totals(now).profitToday();
        return day < 0 ? -day : 0;
    }

    /** Written as a copy and swapped in, so a crash never leaves a broken file. */
    private void save() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(items), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            OrionClient.LOG.error("Could not save ledger.json", e);
        }
    }
}
