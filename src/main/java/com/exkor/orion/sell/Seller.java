package com.exkor.orion.sell;

import com.exkor.orion.EventLog;
import com.exkor.orion.OrionClient;
import com.exkor.orion.OrionConfig;
import com.exkor.orion.buy.AuctionMenu;
import com.exkor.orion.flip.DecisionEngine;
import com.exkor.orion.flip.Fees;
import com.exkor.orion.flip.FlipParser;
import com.exkor.orion.session.Session;
import com.exkor.orion.ui.MenuLock;
import com.exkor.orion.ui.ScreenUtil;
import com.exkor.orion.ui.SignInput;
import net.minecraft.client.Minecraft;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Turns bought items into coins: claims them from "View Bids", lists them as BIN, collects sold auctions and takes
 * back stale or expired ones to relist lower. Only touches auctions that are in the ledger. Runs one short job at a
 * time while the bot is idle and gives the menus to the buyer at once when it needs them.
 */
public final class Seller {
    private static final int CREATE_ITEM_SLOT = 13;
    private static final long ITEM_RETRY_MS = 10 * 60_000L;
    private static final long JOB_GAP_MS = 8_000L;

    private final OrionConfig config;
    private final Ledger ledger;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final Map<String, Long> retryAt = new HashMap<>();
    private volatile Session.State state = Session.State.STOPPED;
    private volatile BooleanSupplier buyerBusy = () -> false;
    private volatile SellChat.Line lastChat = new SellChat.Line(SellChat.Kind.OTHER, 0, null);
    private volatile long lastChatAt;
    private volatile String last = "";
    private long nextJobAt;
    private long nextCheckAt;
    private int ticks;

    public Seller(OrionConfig config, Ledger ledger) {
        this.config = config;
        this.ledger = ledger;
    }

    public void setBuyerBusy(BooleanSupplier buyerBusy) {
        this.buyerBusy = buyerBusy;
    }

    public String last() {
        return last;
    }

    public boolean busy() {
        return busy.get();
    }

    /** Game chat, colour codes removed. */
    public void onChat(String plain) {
        SellChat.Line line = SellChat.classify(plain);
        if (line.kind() != SellChat.Kind.OTHER) {
            lastChat = line;
            lastChatAt = System.currentTimeMillis();
        }
    }

    /** Client thread. */
    public void tick(Session.State state) {
        this.state = state;
        if (++ticks % 40 != 0 || !config.selling.auto || state != Session.State.SKYBLOCK || busy.get()
                || buyerBusy.getAsBoolean()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < nextJobAt) {
            return;
        }
        Runnable job = nextJob(now);
        if (job == null || !busy.compareAndSet(false, true)) {
            return;
        }
        nextJobAt = now + JOB_GAP_MS;
        Thread.ofVirtual().name("orion-sell").start(() -> {
            if (!MenuLock.tryAcquire("seller", 200)) {
                busy.set(false);
                return;
            }
            ScreenUtil.setAbortCheck(() -> MenuLock.buyerWaiting() || state() != Session.State.SKYBLOCK);
            try {
                job.run();
            } catch (ScreenUtil.AutomationAborted e) {
                last = "paused for the buyer";
            } catch (RuntimeException e) {
                OrionClient.LOG.warn("Seller job failed", e);
                last = "error: " + e;
            } finally {
                ScreenUtil.setAbortCheck(null);
                SignInput.clear();
                ScreenUtil.closeAndWait(2_000);
                MenuLock.release();
                busy.set(false);
            }
        });
    }

    private Session.State state() {
        return state;
    }

    private Runnable nextJob(long now) {
        Ledger.Item bought = ledger.first(i -> i.state == Ledger.State.BOUGHT && now - i.boughtAt > 3_000 && ready(i, now));
        if (bought != null) {
            return () -> claim(bought);
        }
        if (ledger.count(Ledger.State.LISTED) < config.rules.maxOpenListings) {
            Ledger.Item claimed = ledger.first(i -> i.state == Ledger.State.CLAIMED && ready(i, now));
            if (claimed != null) {
                return () -> list(claimed);
            }
        }
        if (now >= nextCheckAt && ledger.count(Ledger.State.LISTED) > 0) {
            nextCheckAt = now + config.selling.checkMinutes * 60_000L;
            return this::checkListings;
        }
        return null;
    }

    private boolean ready(Ledger.Item item, long now) {
        synchronized (retryAt) {
            return now >= retryAt.getOrDefault(item.auctionId, 0L);
        }
    }

    private void later(Ledger.Item item, String why) {
        synchronized (retryAt) {
            retryAt.put(item.auctionId, System.currentTimeMillis() + ITEM_RETRY_MS);
        }
        last = item.name + ": " + why;
        EventLog.warn("Seller: " + item.name + ": " + why + "; trying again in 10 min");
    }

    // ---- claim a bought item ----

    private void claim(Ledger.Item item) {
        if (item.tag == null) {
            later(item, "no item id known, claim and list it by hand");
            return;
        }
        if (ScreenUtil.freeInventorySlots() < 1) {
            later(item, "inventory full, cannot claim");
            return;
        }
        if (!openAuctionHouse()) {
            later(item, "auction house did not open (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        int bids = button("View Bids", "Manage Bids", "Your Bids");
        if (bids < 0) {
            later(item, "no 'View Bids' in the auction house (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        ScreenUtil.clickSlot(bids, 0);
        if (!ScreenUtil.waitFor(() -> titleContains("bids"), 4_000)) {
            later(item, "bids did not open (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        ScreenUtil.waitFor(() -> !ScreenUtil.slots().isEmpty(), 1_500);
        ScreenUtil.SlotInfo entry = null;
        for (ScreenUtil.SlotInfo s : ScreenUtil.slots()) {
            if (matches(s, item) && !s.loreContains("ends in")) {
                entry = s;
                break;
            }
        }
        if (entry == null) {
            if (ScreenUtil.inventorySlotOf(item.tag) >= 0) {
                // Not waiting in the bids any more and one is in the inventory: claimed by hand.
                ledger.update(item, i -> i.state = Ledger.State.CLAIMED);
                EventLog.info("Seller: " + item.name + " is already in the inventory");
                return;
            }
            later(item, "not in 'Your Bids' (" + ScreenUtil.containerSignature() + ")");
            return;
        }
        ScreenUtil.clickSlot(entry.index(), 0);
        if (!ScreenUtil.waitFor(() -> button("Collect Auction") >= 0, 4_000)) {
            later(item, "no 'Collect Auction' (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        long clickedAt = System.currentTimeMillis();
        ScreenUtil.clickSlot(button("Collect Auction"), 0);
        boolean got = ScreenUtil.waitFor(() -> ScreenUtil.inventorySlotOf(item.tag) >= 0, 5_000);
        if (!got && chatSince(clickedAt, SellChat.Kind.CLAIM_COOLDOWN)) {
            later(item, "claiming is on cooldown");
            return;
        }
        if (!got) {
            later(item, "claimed, but it is not in the inventory");
            return;
        }
        ledger.update(item, i -> i.state = Ledger.State.CLAIMED);
        last = "claimed " + item.name;
        EventLog.info("Seller: claimed " + item.name);
    }

    // ---- list as BIN ----

    private void list(Ledger.Item item) {
        if (item.tag == null || ScreenUtil.inventorySlotOf(item.tag) < 0) {
            later(item, "not in the inventory, cannot list");
            return;
        }
        int hours = config.rules.listingHours;
        long price = Pricing.listPrice(item.target, item.cost, item.fees, item.listings, config.selling, hours);
        if (price <= item.cost) {
            later(item, "list price " + coins(price) + " would not cover the cost");
            return;
        }
        if (!openCreate()) {
            later(item, "create menu did not open (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        if (!ensureBin()) {
            later(item, "could not switch to BIN (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        String placed = placeItem(item);
        if (placed != null) {
            later(item, placed);
            return;
        }
        if (!setDuration(hours)) {
            later(item, "could not set the duration to " + Pricing.durationLabel(hours) + " (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        if (!setPrice(price)) {
            later(item, "could not set the price to " + coins(price));
            return;
        }
        if (!item.tag.equalsIgnoreCase(String.valueOf(ScreenUtil.slotSkyblockId(CREATE_ITEM_SLOT)))) {
            later(item, "a different item is in the auction slot");
            return;
        }
        int create = button("Create BIN Auction");
        if (create < 0) {
            later(item, "no 'Create BIN Auction' (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        ScreenUtil.clickSlot(create, 0);
        if (!ScreenUtil.waitFor(() -> titleContains("confirm"), 4_000)) {
            later(item, "no confirmation (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        int confirm = button("Confirm");
        if (confirm < 0) {
            later(item, "no 'Confirm' (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        long clickedAt = System.currentTimeMillis();
        ScreenUtil.clickSlot(confirm, 0);
        if (!ScreenUtil.waitFor(() -> chatSince(clickedAt, SellChat.Kind.STARTED), 7_000)) {
            later(item, "no 'Auction started' message (check Manage Auctions)");
            return;
        }
        long fee = Fees.listingFee(price) + Fees.durationFee(hours);
        ledger.update(item, i -> {
            i.state = Ledger.State.LISTED;
            i.listPrice = price;
            i.listedAt = System.currentTimeMillis();
            i.listings++;
            i.fees += fee;
        });
        last = "listed " + item.name + " for " + coins(price);
        EventLog.info("Seller: listed " + item.name + " for " + coins(price) + " (cost " + coins(item.cost) + ")");
    }

    private boolean openCreate() {
        if (!openAuctionHouse()) {
            return false;
        }
        int entry = button("Manage Auctions", "Create Auction");
        if (entry < 0) {
            return false;
        }
        ScreenUtil.waitFor(() -> !anyLoreContains("loading"), 3_000);
        entry = button("Manage Auctions", "Create Auction");
        ScreenUtil.clickSlot(entry, 0);
        if (!ScreenUtil.waitFor(() -> titleContains("manage auctions") || titleContains("create"), 4_000)) {
            return false;
        }
        if (titleContains("manage auctions")) {
            ScreenUtil.waitFor(() -> button("Create Auction") >= 0, 2_000);
            int create = button("Create Auction");
            if (create < 0 || slotLore(create).stream().anyMatch(l -> l.toLowerCase(Locale.ROOT).contains("reached the maximum"))) {
                return false;
            }
            ScreenUtil.clickSlot(create, 0);
            return ScreenUtil.waitFor(() -> titleContains("create"), 4_000);
        }
        return true;
    }

    /** Never list with a starting bid: the item could go for almost nothing. */
    private boolean ensureBin() {
        if (titleContains("create bin auction")) {
            return true;
        }
        int toggle = button("Switch to BIN");
        if (toggle < 0) {
            return false;
        }
        ScreenUtil.clickSlot(toggle, 0);
        return ScreenUtil.waitFor(() -> titleContains("create bin auction"), 3_000);
    }

    /** Puts the item into the auction slot; null on success, else why not. */
    private String placeItem(Ledger.Item item) {
        ScreenUtil.waitFor(() -> ScreenUtil.slotName(CREATE_ITEM_SLOT) != null, 2_000);
        String inSlot = ScreenUtil.slotSkyblockId(CREATE_ITEM_SLOT);
        String slotName = String.valueOf(ScreenUtil.slotName(CREATE_ITEM_SLOT)).toLowerCase(Locale.ROOT);
        if (item.tag.equalsIgnoreCase(String.valueOf(inSlot))) {
            return null;
        }
        if (inSlot != null && !slotName.contains("click an item")) {
            return "another item is already in the auction slot (" + inSlot + ")";
        }
        int from = ScreenUtil.containerInventorySlot(item.tag);
        if (from < 0) {
            return "not found in the inventory while the create menu is open";
        }
        ScreenUtil.clickSlot(from, 0);
        if (!ScreenUtil.waitFor(() -> item.tag.equalsIgnoreCase(String.valueOf(ScreenUtil.slotSkyblockId(CREATE_ITEM_SLOT))), 4_000)) {
            return "did not go into the auction slot (" + ScreenUtil.screenDebugInfo() + ")";
        }
        return null;
    }

    private boolean setDuration(int hours) {
        String wanted = Pricing.durationLabel(hours);
        if (durationShown(wanted)) {
            return true;
        }
        int button = buttonStarting("Duration");
        if (button < 0) {
            return false;
        }
        ScreenUtil.clickSlot(button, 0);
        if (!ScreenUtil.waitFor(() -> titleContains("auction duration"), 3_000)) {
            return false;
        }
        int option = exact(wanted);
        if (option < 0) {
            return false;
        }
        ScreenUtil.clickSlot(option, 0);
        return ScreenUtil.waitFor(() -> titleContains("create bin auction") && durationShown(wanted), 4_000);
    }

    private static boolean durationShown(String wanted) {
        int b = buttonStarting("Duration");
        String name = b >= 0 ? ScreenUtil.slotName(b) : null;
        return name != null && name.toLowerCase(Locale.ROOT).contains(wanted.toLowerCase(Locale.ROOT));
    }

    /** Sets the price with the sign and checks it on the button ("Item price: 1,000,000 coins"). */
    private boolean setPrice(long price) {
        for (int attempt = 0; attempt < 2; attempt++) {
            if (shownPrice() == price) {
                return true;
            }
            int button = buttonStarting("Item price");
            if (button < 0) {
                return false;
            }
            SignInput.set(String.valueOf(price), 600L);
            ScreenUtil.clickSlot(button, 0);
            if (ScreenUtil.waitFor(() -> titleContains("create bin auction") && shownPrice() == price, 7_000)) {
                return true;
            }
            SignInput.clear();
        }
        return false;
    }

    private static long shownPrice() {
        int b = buttonStarting("Item price");
        String name = b >= 0 ? ScreenUtil.slotName(b) : null;
        if (name == null) {
            return -1;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([\\d,]+)").matcher(name);
        return m.find() ? FlipParser.coins(m.group(1)) : -1;
    }

    // ---- collect sold, take back stale and expired ----

    private void checkListings() {
        if (!openAuctionHouse()) {
            last = "auction house did not open";
            return;
        }
        int entry = button("Manage Auctions");
        if (entry < 0) {
            last = "no own auctions shown";
            return;
        }
        ScreenUtil.clickSlot(entry, 0);
        if (!ScreenUtil.waitFor(() -> titleContains("manage auctions"), 4_000)) {
            last = "Manage Auctions did not open";
            return;
        }
        ScreenUtil.waitFor(() -> ScreenUtil.slots().size() > 2, 1_500);
        long now = System.currentTimeMillis();
        for (ScreenUtil.SlotInfo s : ScreenUtil.slots()) {
            Ledger.Item item = listedItem(s);
            if (item == null) {
                continue; // not ours to touch
            }
            if (s.loreContains("status: sold")) {
                collect(s, item, true);
                return;
            }
            if (s.loreContains("status: expired")) {
                collect(s, item, false);
                return;
            }
            if (item.listings <= config.selling.maxRelists
                    && now - item.listedAt > config.selling.relistAfterHours * 3_600_000L) {
                cancel(s, item);
                return;
            }
        }
        last = ledger.count(Ledger.State.LISTED) + " listed, nothing sold yet";
    }

    /** The LISTED ledger item shown in this Manage Auctions slot: same id and the same BIN price. */
    private Ledger.Item listedItem(ScreenUtil.SlotInfo s) {
        long price = AuctionMenu.price(s.lore());
        return ledger.first(i -> i.state == Ledger.State.LISTED && i.tag != null && i.tag.equalsIgnoreCase(String.valueOf(s.id()))
                && (price <= 0 || price == i.listPrice));
    }

    private void collect(ScreenUtil.SlotInfo s, Ledger.Item item, boolean sold) {
        ScreenUtil.clickSlot(s.index(), 0);
        if (!ScreenUtil.waitFor(() -> button("Collect Auction") >= 0, 4_000)) {
            later(item, "no 'Collect Auction' (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        long clickedAt = System.currentTimeMillis();
        ScreenUtil.clickSlot(button("Collect Auction"), 0);
        if (sold) {
            if (!ScreenUtil.waitFor(() -> chatSince(clickedAt, SellChat.Kind.COLLECTED_COINS), 5_000)) {
                later(item, "collected, but no coins message (check the purse)");
                return;
            }
            long coins = lastChat.coins();
            ledger.update(item, i -> {
                i.state = Ledger.State.COLLECTED;
                i.collected = coins;
                i.collectedAt = System.currentTimeMillis();
            });
            Long profit = item.profit();
            last = "sold " + item.name + " for " + coins(coins);
            EventLog.warn("Seller: sold " + item.name + ", collected " + coins(coins) + " (profit "
                    + (profit == null ? "?" : coins(profit)) + ")");
        } else {
            if (!ScreenUtil.waitFor(() -> ScreenUtil.inventorySlotOf(item.tag) >= 0, 5_000)) {
                later(item, "expired auction collected, but the item is not in the inventory");
                return;
            }
            ledger.update(item, i -> i.state = Ledger.State.CLAIMED);
            EventLog.info("Seller: " + item.name + " did not sell, relisting lower");
        }
    }

    private void cancel(ScreenUtil.SlotInfo s, Ledger.Item item) {
        if (ScreenUtil.freeInventorySlots() < 1) {
            later(item, "inventory full, cannot take back the listing");
            return;
        }
        ScreenUtil.clickSlot(s.index(), 0);
        if (!ScreenUtil.waitFor(() -> button("Cancel Auction") >= 0, 4_000)) {
            later(item, "no 'Cancel Auction' (" + ScreenUtil.screenDebugInfo() + ")");
            return;
        }
        ScreenUtil.clickSlot(button("Cancel Auction"), 0);
        if (!ScreenUtil.waitFor(() -> ScreenUtil.inventorySlotOf(item.tag) >= 0, 6_000)) {
            later(item, "cancelled, but the item is not back in the inventory");
            return;
        }
        ledger.update(item, i -> i.state = Ledger.State.CLAIMED);
        EventLog.info("Seller: took back " + item.name + " after " + config.selling.relistAfterHours + " h, relisting lower");
    }

    // ---- helpers ----

    private boolean openAuctionHouse() {
        ScreenUtil.closeAndWait(1_500);
        ScreenUtil.checkAbort();
        ScreenUtil.onClient(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player != null) {
                client.player.connection.sendCommand("ah");
            }
        });
        return ScreenUtil.waitFor(() -> titleContains("auction house"), 5_000)
                && ScreenUtil.waitFor(() -> button("View Bids", "Manage Auctions", "Create Auction") >= 0, 2_000);
    }

    private static boolean matches(ScreenUtil.SlotInfo s, Ledger.Item item) {
        if (item.tag != null && s.id() != null) {
            return item.tag.equalsIgnoreCase(s.id());
        }
        return ScreenUtil.sameName(s.name(), item.name.replaceAll("[!.✪✦]+$", ""));
    }

    private boolean chatSince(long at, SellChat.Kind kind) {
        return lastChatAt >= at && lastChat.kind() == kind;
    }

    private static boolean titleContains(String text) {
        String title = ScreenUtil.screenTitle();
        return title != null && title.toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT));
    }

    /** First slot whose name contains one of the texts (in this order of preference). */
    private static int button(String... texts) {
        List<ScreenUtil.SlotInfo> slots = ScreenUtil.slots();
        for (String text : texts) {
            String t = text.toLowerCase(Locale.ROOT);
            for (ScreenUtil.SlotInfo s : slots) {
                if (s.name().toLowerCase(Locale.ROOT).contains(t)) {
                    return s.index();
                }
            }
        }
        return -1;
    }

    private static int buttonStarting(String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        for (ScreenUtil.SlotInfo s : ScreenUtil.slots()) {
            if (s.name().toLowerCase(Locale.ROOT).startsWith(p)) {
                return s.index();
            }
        }
        return -1;
    }

    private static int exact(String name) {
        for (ScreenUtil.SlotInfo s : ScreenUtil.slots()) {
            if (s.name().equalsIgnoreCase(name)) {
                return s.index();
            }
        }
        return -1;
    }

    private static boolean anyLoreContains(String text) {
        for (ScreenUtil.SlotInfo s : ScreenUtil.slots()) {
            if (s.loreContains(text)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> slotLore(int slot) {
        return ScreenUtil.slotLore(slot);
    }

    private static String coins(long n) {
        return DecisionEngine.coins(n);
    }
}
