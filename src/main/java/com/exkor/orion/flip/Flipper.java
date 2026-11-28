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
 * Practice only for now: a "buy" decision is recorded, never acted on.
 */
public final class Flipper {
    private static final int SCOREBOARD_TICKS = 20 * 60;

    private final OrionConfig config;
    private final FlipFeed feed = new FlipFeed();
    private final PracticeExposure exposure = new PracticeExposure();
    private final FlipSource source;
    private int ticks;
    private List<String> lastScoreboard = List.of();

    public Flipper(OrionConfig config, Path dataDir) {
        this.config = config;
        this.source = new CoflnetSource(dataDir, config.rules, this::onFlip);
    }

    public FlipFeed feed() {
        return feed;
    }

    public FlipSource.Status sourceStatus() {
        return source.status();
    }

    void onFlip(Flip flip) {
        long now = System.currentTimeMillis();
        Decision decision = DecisionEngine.decide(flip, config.rules, exposure, ScreenUtil.lastKnownPurse(), now);
        feed.add(flip, decision);
        if (decision.buy()) {
            exposure.recordBuy(now);
            EventLog.info((config.practiceMode ? "Would buy " : "Buy ") + flip.itemName() + " for "
                    + DecisionEngine.coins(flip.price()) + ": " + decision.reason());
        }
    }

    /** Client thread. */
    public void tick(Minecraft client, Session.State state) {
        if (!config.coflnetEnabled) {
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
        source.shutdown();
    }
}
