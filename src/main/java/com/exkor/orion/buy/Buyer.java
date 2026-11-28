package com.exkor.orion.buy;

import com.exkor.orion.EventLog;
import com.exkor.orion.OrionClient;
import com.exkor.orion.OrionConfig;
import com.exkor.orion.data.SkyblockId;
import com.exkor.orion.flip.DecisionEngine;
import com.exkor.orion.flip.Flip;
import com.exkor.orion.sell.Ledger;
import com.exkor.orion.session.Session;
import com.exkor.orion.ui.MenuLock;
import com.exkor.orion.ui.ScreenUtil;
import net.minecraft.client.Minecraft;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Opens a flip's auction and buys it: /viewauction, check item and price, Buy Item Right Now, check the price again,
 * Confirm, read the result from chat. In practice mode it stops after the checks and never clicks Buy.
 * One auction at a time; every step checks the menu it expects and backs out otherwise.
 */
public final class Buyer {
    /** Times are ms after the flip arrived; -1 = step not reached. */
    public record Attempt(long id, long time, String auctionId, String item, long price, long target, boolean live,
                          long command, long view, long buy, long confirm, long result, String outcome) {}

    private static final int ITEM_SLOT = 13;
    private static final long CONFIRM_WAIT_MS = 8_000L;

    private final OrionConfig config;
    private final Ledger ledger;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ArrayDeque<Attempt> attempts = new ArrayDeque<>();
    private volatile Session.State state = Session.State.STOPPED;
    /** Live mode is never saved: every start is practice, and going live always takes the app's confirmation. */
    private volatile boolean live;
    /** Bumped by every mode change and the kill switch; a walk started under another value aborts. */
    private final AtomicLong epoch = new AtomicLong();
    private volatile long chatAt;
    private volatile AuctionMenu.Outcome chatOutcome = AuctionMenu.Outcome.OTHER;
    private volatile long chatPaid = -1;
    private long nextId = System.currentTimeMillis();

    public Buyer(OrionConfig config, Ledger ledger) {
        this.config = config;
        this.ledger = ledger;
        config.practiceMode = true;
    }

    public void setState(Session.State state) {
        this.state = state;
    }

    public boolean live() {
        return live;
    }

    public long epoch() {
        return epoch.get();
    }

    /** The most one live buy may cost. */
    public long liveCap() {
        return Math.min(config.rules.maxPrice, config.buying.liveMaxPrice);
    }

    /** Live buying on (after the app's confirmation). Until the next restart, kill switch or "practice". */
    public synchronized void goLive() {
        epoch.incrementAndGet();
        live = true;
        config.practiceMode = false;
        EventLog.warn("LIVE BUYING ON: up to " + DecisionEngine.coins(liveCap()) + " per auction, "
                + config.rules.maxBuysPerHour + " per hour");
    }

    /** Kill switch: practice mode, and the auction being bought is abandoned at its next step. */
    public synchronized void kill() {
        epoch.incrementAndGet();
        live = false;
        config.practiceMode = true;
        EventLog.warn("Kill switch: live buying off");
    }

    public synchronized void practice() {
        epoch.incrementAndGet();
        live = false;
        config.practiceMode = true;
        EventLog.info("Practice mode on");
    }

    public synchronized List<Attempt> attemptsAfter(long afterId) {
        List<Attempt> out = new ArrayList<>();
        for (Attempt a : attempts) {
            if (a.id() > afterId) {
                out.add(a);
            }
        }
        return out;
    }

    public boolean busy() {
        return busy.get();
    }

    /** Game chat, colour codes removed. */
    public void onChat(String plain) {
        AuctionMenu.Outcome outcome = AuctionMenu.classify(plain);
        if (outcome != AuctionMenu.Outcome.OTHER) {
            chatOutcome = outcome;
            chatPaid = AuctionMenu.paid(plain);
            chatAt = System.currentTimeMillis();
        }
    }

    /**
     * A flip the decision engine wants, decided in the mode {@code live} read at {@code decidedEpoch}. Returns null if
     * it will be opened, else why not. Called with the decision lock held, so the limits see this buy first.
     */
    public String offer(Flip flip, boolean live, long decidedEpoch) {
        long now = System.currentTimeMillis();
        if (decidedEpoch != epoch.get() || live != this.live) {
            return "mode changed while deciding";
        }
        if (state != Session.State.SKYBLOCK) {
            return "not on SkyBlock";
        }
        if (now - flip.receivedAt() > config.buying.maxFlipAgeSeconds * 1000L) {
            return "flip too old";
        }
        if (live && flip.price() > liveCap()) {
            return "above the live cap of " + DecisionEngine.coins(liveCap());
        }
        if (!busy.compareAndSet(false, true)) {
            return "busy with another auction";
        }
        Thread.ofVirtual().name("orion-buy").start(() -> run(flip, live, decidedEpoch));
        return null;
    }

    private void run(Flip flip, boolean live, long startEpoch) {
        long[] t = {-1, -1, -1, -1, -1};
        String outcome;
        if (!MenuLock.acquireForBuyer(2_000)) {
            busy.set(false);
            record(flip, live, t, "skipped: menus in use (" + MenuLock.holder() + ")");
            return;
        }
        ScreenUtil.setAbortCheck(() -> epoch.get() != startEpoch || state != Session.State.SKYBLOCK);
        try {
            outcome = epoch.get() != startEpoch ? "aborted: mode changed" : walk(flip, live, t);
        } catch (ScreenUtil.AutomationAborted e) {
            outcome = epoch.get() != startEpoch ? "aborted: kill switch / mode change" : "aborted: left SkyBlock";
        } catch (RuntimeException e) {
            OrionClient.LOG.warn("Buy flow failed", e);
            outcome = "error: " + e;
        } finally {
            ScreenUtil.setAbortCheck(null);
            ScreenUtil.closeAndWait(2_000);
            MenuLock.release();
            busy.set(false);
        }
        record(flip, live, t, outcome);
    }

    private String walk(Flip flip, boolean live, long[] t) {
        long base = flip.receivedAt();
        if (Boolean.TRUE.equals(ScreenUtil.sync(() -> Minecraft.getInstance().gui.screen() != null))) {
            ScreenUtil.closeAndWait(1_000);
        }
        long openedAt = System.currentTimeMillis();
        chatOutcome = AuctionMenu.Outcome.OTHER;
        command("viewauction " + flip.auctionId());
        t[0] = System.currentTimeMillis() - base;
        boolean notFound = false;
        long deadline = openedAt + 4_000;
        while (System.currentTimeMillis() < deadline && !titleContains("Auction View")) {
            if (chatAt >= openedAt && chatOutcome == AuctionMenu.Outcome.LOST) {
                notFound = true; // "This auction wasn't found!": sold before the flip reached us
                break;
            }
            ScreenUtil.sleep(30);
        }
        if (notFound) {
            t[4] = System.currentTimeMillis() - base;
            return "too late: already sold";
        }
        if (!titleContains("Auction View")) {
            return "too late: auction did not open";
        }
        if (!titleContains(AuctionMenu.BIN_VIEW)) {
            return "skipped: not a BIN auction (" + ScreenUtil.screenTitle() + ")";
        }
        ScreenUtil.waitFor(() -> ScreenUtil.slotName(ITEM_SLOT) != null && ScreenUtil.findButton(AuctionMenu.BUY_BUTTON) >= 0, 1_500);
        t[1] = System.currentTimeMillis() - base;

        int buy = ScreenUtil.findButton(AuctionMenu.BUY_BUTTON);
        List<String> buyLore = buy >= 0 ? ScreenUtil.slotLore(buy) : List.of();
        if (buy < 0 || AuctionMenu.unavailable(buyLore)) {
            return "too late: already sold";
        }
        String mismatch = checkItem(flip);
        if (mismatch != null) {
            return "skipped: " + mismatch;
        }
        long shown = AuctionMenu.price(buyLore);
        if (shown <= 0) {
            log("no price on the buy button: " + String.join(" | ", buyLore));
            return "skipped: no price shown";
        }
        if (shown > flip.price()) {
            return "skipped: price is " + coins(shown) + ", flip said " + coins(flip.price());
        }
        if (!live) {
            return "practice: checks passed at " + coins(shown) + ", not bought";
        }
        if (shown > liveCap()) {
            return "skipped: " + coins(shown) + " is above the live cap of " + coins(liveCap());
        }

        long sentAt = System.currentTimeMillis();
        chatOutcome = AuctionMenu.Outcome.OTHER;
        if (!pressBuy()) {
            return lostOrLate(sentAt, "too late: buy button did not open the confirmation");
        }
        t[2] = System.currentTimeMillis() - base;
        int confirm = ScreenUtil.findButton("Confirm");
        if (confirm < 0) {
            return "skipped: no Confirm button (" + ScreenUtil.screenDebugInfo() + ")";
        }
        long confirmPrice = AuctionMenu.price(ScreenUtil.slotLore(confirm));
        if (confirmPrice <= 0) {
            confirmPrice = AuctionMenu.price(ScreenUtil.slotLore(ITEM_SLOT));
        }
        if (confirmPrice <= 0) {
            log("no price on Confirm Purchase: " + String.join(" | ", ScreenUtil.slotLore(confirm)));
            return "skipped: no price on the confirmation";
        }
        if (confirmPrice > shown) {
            return "skipped: confirm price " + coins(confirmPrice) + " is above " + coins(shown);
        }
        ScreenUtil.clickSlot(confirm, 0);
        t[3] = System.currentTimeMillis() - base;
        ScreenUtil.waitFor(() -> chatAt >= sentAt && chatOutcome != AuctionMenu.Outcome.OTHER, 4_000);
        t[4] = System.currentTimeMillis() - base;
        if (chatAt >= sentAt && chatOutcome == AuctionMenu.Outcome.LOST) {
            return "lost: someone else was faster";
        }
        boolean confirmed = chatAt >= sentAt && chatOutcome == AuctionMenu.Outcome.BOUGHT;
        long paid = confirmed && chatPaid > 0 ? chatPaid : confirmPrice;
        // Without a purchase message the coins may still be gone: count it, so the limits stay on the safe side.
        ledger.bought(flip.auctionId(), flip.itemName(), flip.tag(), paid, flip.target(), System.currentTimeMillis());
        return confirmed ? "bought for " + coins(paid) : "unconfirmed: no purchase message, counted as bought (check the AH)";
    }

    /** Clicks Buy (again while the fresh-auction grace period lasts) until Confirm Purchase opens. */
    private boolean pressBuy() {
        long deadline = System.currentTimeMillis() + CONFIRM_WAIT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (titleContains(AuctionMenu.CONFIRM)) {
                return ScreenUtil.waitFor(() -> ScreenUtil.findButton("Confirm") >= 0, 1_500);
            }
            if (!titleContains(AuctionMenu.BIN_VIEW)) {
                return false;
            }
            int buy = ScreenUtil.findButton(AuctionMenu.BUY_BUTTON);
            List<String> lore = buy >= 0 ? ScreenUtil.slotLore(buy) : List.of();
            if (buy < 0 || AuctionMenu.unavailable(lore)) {
                return false;
            }
            if (AuctionMenu.coolingDown(lore)) {
                ScreenUtil.sleep(ScreenUtil.jitterAround(150, 30)); // grace period of a fresh auction: wait, don't click
                continue;
            }
            ScreenUtil.clickSlot(buy, 0);
            ScreenUtil.waitFor(() -> titleContains(AuctionMenu.CONFIRM), ScreenUtil.jitterAround(250, 60));
        }
        return titleContains(AuctionMenu.CONFIRM);
    }

    /** The auction shows the flip's item: same SkyBlock id when known, else the same name. */
    private static String checkItem(Flip flip) {
        String id = ScreenUtil.slotSkyblockId(ITEM_SLOT);
        if (id != null && SkyblockId.GENERIC.contains(id)) {
            // Runes, potions, multi-enchant books...: the seller could not find it again by id, so don't buy.
            return "item type " + id + " is not supported yet";
        }
        if (flip.tag() != null && id != null && !id.isEmpty()) {
            return flip.tag().equalsIgnoreCase(id) ? null : "different item " + id + " (flip: " + flip.tag() + ")";
        }
        String name = ScreenUtil.slotName(ITEM_SLOT);
        String expected = flip.itemName().replaceAll("[!✪✦]+$", "").trim();
        if (name == null || !ScreenUtil.cleanSpecials(name).toLowerCase().contains(ScreenUtil.cleanSpecials(expected).toLowerCase())) {
            return "different item '" + name + "' (flip: " + flip.itemName() + ")";
        }
        return null;
    }

    private String lostOrLate(long sentAt, String fallback) {
        return chatAt >= sentAt && chatOutcome == AuctionMenu.Outcome.LOST ? "lost: someone else was faster" : fallback;
    }

    private void record(Flip flip, boolean live, long[] t, String outcome) {
        Attempt a;
        synchronized (this) {
            a = new Attempt(nextId++, System.currentTimeMillis(), flip.auctionId(), flip.itemName(), flip.price(),
                    flip.target(), live, t[0], t[1], t[2], t[3], t[4], outcome);
            attempts.addLast(a);
            while (attempts.size() > 100) {
                attempts.removeFirst();
            }
        }
        String timing = t[1] >= 0 ? " (menu " + t[1] + " ms" + (t[3] >= 0 ? ", confirm " + t[3] + " ms" : "") + ")" : "";
        String line = (live ? "Buy " : "Practice ") + flip.itemName() + " " + coins(flip.price()) + ": " + outcome + timing;
        if (outcome.startsWith("bought") || outcome.startsWith("unconfirmed")) {
            EventLog.warn(line, "buy");
            com.exkor.orion.alert.Alerts.send(com.exkor.orion.alert.Alerts.Topic.BUY, "🛒 " + line);
        } else {
            EventLog.info(line);
        }
    }

    private static boolean titleContains(String text) {
        String title = ScreenUtil.screenTitle();
        return title != null && title.contains(text);
    }

    private static void command(String command) {
        ScreenUtil.checkAbort();
        ScreenUtil.onClient(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player != null) {
                client.player.connection.sendCommand(command);
            }
        });
    }

    private static void log(String text) {
        OrionClient.LOG.info("[Buyer] {}", text);
    }

    private static String coins(long n) {
        return DecisionEngine.coins(n);
    }
}
