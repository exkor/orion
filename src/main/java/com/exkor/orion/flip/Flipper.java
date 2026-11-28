package com.exkor.orion.flip;

import com.exkor.orion.EventLog;
import com.exkor.orion.OrionConfig;
import com.exkor.orion.buy.Buyer;
import com.exkor.orion.sell.Ledger;
import com.exkor.orion.session.Session;
import com.exkor.orion.ui.ScreenUtil;
import net.minecraft.client.Minecraft;

import java.nio.file.Path;
import java.util.List;

/**
 * Receives flips, decides on each, keeps the feed and hands "buy" decisions to the {@link Buyer} (which only walks
 * the menus in practice mode). The source runs only while the bot is on SkyBlock.
 */
public final class Flipper {
    private static final int SCOREBOARD_TICKS = 20 * 60;
    /** A purse read longer ago than this is not trusted for a decision. */
    private static final long PURSE_MAX_AGE_MS = 60_000L;

    private final OrionConfig config;
    private final FlipFeed feed = new FlipFeed();
    private final PracticeExposure practice = new PracticeExposure();
    private final Ledger purchases;
    private final Buyer buyer;
    private final FlipSource source;
    private int ticks;
    private List<String> lastScoreboard = List.of();
    private java.time.LocalDate lossAlertDay;

    public Flipper(OrionConfig config, Path dataDir, Buyer buyer, Ledger purchases) {
        this.config = config;
        this.buyer = buyer;
        this.purchases = purchases;
        FlipSource created = null;
        if (config.coflnetEnabled) {
            try {
                created = new CoflnetSource(dataDir, config.rules, this::onFlip);
            } catch (RuntimeException | LinkageError e) {
                EventLog.error("Coflnet disabled: it could not start (" + e + ")");
            }
        }
        this.source = created;
    }

    public FlipFeed feed() {
        return feed;
    }

    public FlipSource.Status sourceStatus() {
        return source == null ? new FlipSource.Status("Coflnet", false, false, null, "disabled") : source.status();
    }

    /** Synchronized: flips arrive on many threads, and the limits must be checked and counted as one step. */
    synchronized void onFlip(Flip flip) {
        long now = System.currentTimeMillis();
        long purse = now - ScreenUtil.lastKnownPurseAt() <= PURSE_MAX_AGE_MS ? ScreenUtil.lastKnownPurse() : -1;
        long epoch = buyer.epoch();
        boolean live = buyer.live();
        Exposure exposure = live ? purchases : practice;
        Decision decision = DecisionEngine.decide(flip, config.rules, exposure, purse, now);
        feed.add(flip, decision);
        if (!decision.buy()) {
            java.time.LocalDate today = java.time.LocalDate.now();
            if (live && decision.reason().equals("daily loss limit reached") && !today.equals(lossAlertDay)) {
                lossAlertDay = today; // once a day, not on every flip
                EventLog.warn("Daily loss limit reached: no more buys today");
                com.exkor.orion.alert.Alerts.send(com.exkor.orion.alert.Alerts.Topic.LOSS_LIMIT,
                        "🛑 Daily loss limit reached: no more buys today.");
            }
            return;
        }
        if (!live) {
            practice.recordBuy(now);
            EventLog.info("Would buy " + flip.itemName() + " for " + DecisionEngine.coins(flip.price()) + ": " + decision.reason());
        }
        String notOpened = buyer.offer(flip, live, epoch);
        if (notOpened != null) {
            EventLog.info((live ? "Not bought " : "Not opened ") + flip.itemName() + ": " + notOpened);
        }
    }

    /** Client thread. */
    public void tick(Minecraft client, Session.State state) {
        if (source == null) {
            return;
        }
        ticks++;
        boolean online = state == Session.State.SKYBLOCK || state == Session.State.JOINING || state == Session.State.LIMBO;
        if (state == Session.State.SKYBLOCK && !source.connected() && ticks % 200 == 0) {
            source.start(client.getUser().getName());
        } else if (!online && source.connected()) {
            source.stop();
        }
        if (state == Session.State.SKYBLOCK && source.connected() && ticks % SCOREBOARD_TICKS == 0) {
            List<String> lines = ScreenUtil.sidebarLines();
            if (!lines.equals(lastScoreboard)) {
                lastScoreboard = lines;
                source.updateScoreboard(lines);
            }
        }
    }

    /** After the rules changed in the app. */
    public void rulesChanged() {
        if (source != null) {
            source.reconfigure();
        }
    }

    public void shutdown() {
        if (source != null) {
            source.shutdown();
        }
    }
}
