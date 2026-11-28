package com.exkor.orion.flip;

import com.exkor.orion.EventLog;
import com.exkor.orion.OrionConfig;
import com.exkor.orion.session.Session;
import com.exkor.orion.ui.ScreenUtil;
import net.minecraft.client.Minecraft;

import java.nio.file.Path;
import java.util.List;

/**
 * Receives flips, decides on each and keeps the feed. The source runs only while the bot is on SkyBlock.
 * Nothing is bought yet (phase 3): a "buy" decision is only recorded.
 */
public final class Flipper {
    private static final int SCOREBOARD_TICKS = 20 * 60;
    /** A purse read longer ago than this is not trusted for a decision. */
    private static final long PURSE_MAX_AGE_MS = 60_000L;

    private final OrionConfig config;
    private final FlipFeed feed = new FlipFeed();
    private final PracticeExposure exposure = new PracticeExposure();
    private final FlipSource source;
    private int ticks;
    private List<String> lastScoreboard = List.of();

    public Flipper(OrionConfig config, Path dataDir) {
        this.config = config;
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
        Decision decision = DecisionEngine.decide(flip, config.rules, exposure, purse, now);
        feed.add(flip, decision);
        if (decision.buy()) {
            exposure.recordBuy(now);
            EventLog.info("Would buy " + flip.itemName() + " for " + DecisionEngine.coins(flip.price()) + ": " + decision.reason());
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

    public void shutdown() {
        if (source != null) {
            source.shutdown();
        }
    }
}
