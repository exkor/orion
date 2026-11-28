package com.exkor.orion.buy;

import com.exkor.orion.EventLog;
import com.exkor.orion.OrionClient;
import com.exkor.orion.OrionConfig;
import com.exkor.orion.data.SkyblockId;
import com.exkor.orion.flip.DecisionEngine;
import com.exkor.orion.flip.Flip;
import com.exkor.orion.session.Session;
import com.exkor.orion.ui.MenuLock;
import com.exkor.orion.ui.ScreenUtil;
import net.minecraft.client.Minecraft;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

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
    private final Purchases purchases;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ArrayDeque<Attempt> attempts = new ArrayDeque<>();
    private volatile Session.State state = Session.State.STOPPED;
    private volatile boolean killed;
    private volatile long chatAt;
    private volatile AuctionMenu.Outcome chatOutcome = AuctionMenu.Outcome.OTHER;
    private volatile long chatPaid = -1;
    private long nextId = System.currentTimeMillis();

    public Buyer(OrionConfig config, Purchases purchases) {
        this.config = config;
        this.purchases = purchases;
    }

    public void setState(Session.State state) {
        this.state = state;
    }

    public boolean live() {
        return !config.practiceMode;
    }

    /** Live buying on (after the app's confirmation). */
    public void goLive() {
        killed = false;
        config.practiceMode = false;
        config.save();
        EventLog.warn("LIVE BUYING ON: up to " + DecisionEngine.coins(Math.min(config.rules.maxPrice, config.buying.liveMaxPrice))
                + " per auction, " + config.rules.maxBuysPerHour + " per hour");
    }

    /** Kill switch: back to practice and abort the auction being bought. */
    public void kill() {
        killed = true;
        config.practiceMode = true;
        config.save();
        EventLog.warn("Kill switch: live buying off");
    }

    /** Practice mode again, without aborting a walk in progress. */
    public void practice() {
        config.practiceMode = true;
        config.save();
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
     * A flip the decision engine wants. Returns null if it will be opened, else why not.
     * Called with the decision lock held, so the hourly limit sees this buy before the next flip.
     */
    public String offer(Flip flip) {
        long now = System.currentTimeMillis();
        boolean live = live();
        if (state != Session.State.SKYBLOCK) {
            return "not on SkyBlock";
        }
        if (now - flip.receivedAt() > config.buying.maxFlipAgeSeconds * 1000L) {
            return "flip too old";
        }
        if (live && flip.price() > config.buying.liveMaxPrice) {
            return "above the live cap of " + DecisionEngine.coins(config.buying.liveMaxPrice);
        }
        if (!busy.compareAndSet(false, true)) {
            return "busy with another auction";
        }
        killed = false;
        Thread.ofVirtual().name("orion-buy").start(() -> run(flip, live));
        return null;
    }

    private void run(Flip flip, boolean live) {
        long[] t = {-1, -1, -1, -1, -1};
        String outcome;
        if (!MenuLock.tryAcquire("buyer", 300)) {
            busy.set(false);
            record(flip, live, t, "skipped: menus in use (" + MenuLock.holder() + ")");
            return;
        }
        ScreenUtil.setAbortCheck(() -> killed || state != Session.State.SKYBLOCK);
        try {
            outcome = walk(flip, live, t);
        } catch (ScreenUtil.AutomationAborted e) {
            outcome = killed ? "aborted: kill switch" : "aborted: left SkyBlock";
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
        if (shown > config.buying.liveMaxPrice || shown > config.rules.maxPrice) {
            return "skipped: " + coins(shown) + " is above the cap";
        }

        long sentAt = System.currentTimeMillis();
        chatOutcome = AuctionMenu.Outcome.OTHER;
        if (!pressBuy()) {
            return lostOrLate(sentAt, "too late: buy button did not open the confirmation");
        }
        t[2] = System.currentTimeMillis() - base;
        int confirm = ScreenUtil.findButton("Confirm");
        long confirmPrice = confirm >= 0 ? AuctionMenu.price(ScreenUtil.slotLore(confirm)) : -1;
        if (confirm < 0) {
            return "skipped: no Confirm button (" + ScreenUtil.screenDebugInfo() + ")";
        }
        if (confirmPrice > 0 && confirmPrice > shown) {
            return "skipped: confirm price " + coins(confirmPrice) + " is above " + coins(shown);
        }
        ScreenUtil.clickSlot(confirm, 0);
        t[3] = System.currentTimeMillis() - base;
        ScreenUtil.waitFor(() -> chatAt >= sentAt && chatOutcome != AuctionMenu.Outcome.OTHER, 4_000);
        t[4] = System.currentTimeMillis() - base;
        if (chatAt >= sentAt && chatOutcome == AuctionMenu.Outcome.BOUGHT) {
            long paid = chatPaid > 0 ? chatPaid : shown;
            purchases.add(new Purchases.Purchase(System.currentTimeMillis(), flip.auctionId(), flip.itemName(),
                    flip.tag(), paid, flip.target()));
            return "bought for " + coins(paid);
        }
        if (chatAt >= sentAt && chatOutcome == AuctionMenu.Outcome.LOST) {
            return "lost: someone else was faster";
        }
        return "unknown: no purchase message (check the AH)";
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
            if (buy < 0 || AuctionMenu.unavailable(ScreenUtil.slotLore(buy))) {
                return false;
            }
            ScreenUtil.clickSlot(buy, 0);
            ScreenUtil.waitFor(() -> titleContains(AuctionMenu.CONFIRM), ScreenUtil.jitterAround(250, 60));
        }
        return titleContains(AuctionMenu.CONFIRM);
    }

    /** The auction shows the flip's item: same SkyBlock id when known, else the same name. */
    private static String checkItem(Flip flip) {
        String id = ScreenUtil.slotSkyblockId(ITEM_SLOT);
        if (flip.tag() != null && id != null && !id.isEmpty() && !SkyblockId.GENERIC.contains(id)) {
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
        if (outcome.startsWith("bought")) {
            EventLog.warn(line);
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
