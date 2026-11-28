package com.exkor.orion.session;

import com.exkor.orion.EventLog;
import com.exkor.orion.OrionConfig;
import com.exkor.orion.ui.ScreenUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerReconfigScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps the bot on SkyBlock: connects, asks Hypixel where it is (/locraw), walks from limbo or a lobby to SkyBlock,
 * and reconnects with growing waits after kicks. All methods except {@link #status()} run on the client thread.
 */
public final class Session {
    public enum State { STOPPED, WAITING, CONNECTING, JOINING, LIMBO, SKYBLOCK, PAUSED }

    public record Status(State state, String location, String account, long purse, long onlineSince,
                         long nextAttemptAt, int failures, String lastDisconnect, long startedAt, boolean practice) {}

    private static final long CONNECT_TIMEOUT_MS = 60_000L;
    private static final long COMMAND_GAP_MS = 15_000L;
    private static final long LOCRAW_DELAY_MS = 2_000L;
    private static final long LOCRAW_RETRY_MS = 10_000L;
    private static final long LOCRAW_PERIOD_MS = 5 * 60_000L;
    private static final int MAX_JOIN_COMMANDS = 6;

    private final OrionConfig config;
    private final Backoff backoff = new Backoff();
    private final long startedAt = System.currentTimeMillis();

    private State state;
    private long nextAttemptAt;
    private long connectStartedAt;
    private long cancelJoinUntil;
    private long switchingSince;
    private long onlineSince;
    private long sessionEndAt;
    private long pauseUntil;
    private ClientLevel lastLevel;
    private long worldSince;
    private Location location;
    private boolean locrawPending;
    private long locrawSentAt;
    private long lastCommandAt;
    private int joinCommands;
    private String lastDisconnect;
    private int ticks;
    private volatile Status status;

    public Session(OrionConfig config) {
        this.config = config;
        this.state = config.autoConnect ? State.WAITING : State.STOPPED;
        publish(Minecraft.getInstance());
    }

    public Status status() {
        return status;
    }

    // ---- controls (from the app) ----

    public void start() {
        if (state == State.STOPPED || state == State.PAUSED || state == State.WAITING) {
            backoff.reset();
            state = State.WAITING;
            nextAttemptAt = 0;
            EventLog.info("Start");
        }
    }

    public void stop() {
        leave(Minecraft.getInstance());
        state = State.STOPPED;
        EventLog.info("Stop: disconnected, waiting for Start");
    }

    public void reconnect() {
        leave(Minecraft.getInstance());
        backoff.reset();
        state = State.WAITING;
        nextAttemptAt = System.currentTimeMillis() + 3_000L;
        EventLog.info("Reconnect");
    }

    // ---- tick ----

    public void tick(Minecraft client) {
        if (++ticks % 10 == 0) {
            publish(client);
        }
        if (client.gui.overlay() != null) {
            return; // still loading
        }
        boolean inWorld = client.level != null && client.player != null;
        if (inWorld && client.isLocalServer()) {
            return; // singleplayer (dev, self-test)
        }
        long now = System.currentTimeMillis();
        if (inWorld && now < cancelJoinUntil && (state == State.STOPPED || state == State.PAUSED)) {
            // A connection that was still in progress when we stopped has come through: leave again.
            cancelJoinUntil = 0;
            disconnect(client);
            return;
        }
        switch (state) {
            case STOPPED -> { }
            case PAUSED -> {
                if (now >= pauseUntil) {
                    state = State.WAITING;
                    nextAttemptAt = now;
                    EventLog.info("Pause over");
                }
            }
            case WAITING -> {
                if (inWorld) {
                    joined(now);
                } else if (now >= nextAttemptAt && !connectionOpen(client.gui.screen())) {
                    connect(client, now);
                }
            }
            case CONNECTING -> {
                if (inWorld) {
                    joined(now);
                } else if (connectionGone(client.gui.screen())) {
                    lost(client, now, reason(client.gui.screen(), "connection failed"));
                } else if (now - connectStartedAt > CONNECT_TIMEOUT_MS) {
                    leave(client);
                    lost(client, now, "connection timed out");
                }
            }
            case JOINING, LIMBO, SKYBLOCK -> {
                if (inWorld) {
                    switchingSince = 0;
                    inWorld(client, now);
                } else if (connectionGone(client.gui.screen())) {
                    switchingSince = 0;
                    lost(client, now, reason(client.gui.screen(), "connection lost"));
                } else if (switchingSince == 0) {
                    switchingSince = now; // Hypixel moving us to another server: same connection, no world for a moment
                } else if (now - switchingSince > CONNECT_TIMEOUT_MS) {
                    Screen open = client.gui.screen();
                    String screen = open == null ? "no screen" : open.getClass().getSimpleName();
                    switchingSince = 0;
                    leave(client);
                    lost(client, now, "stuck switching servers (" + screen + ")");
                }
            }
        }
    }

    /** Connecting, loading a world, or being moved to another server: never start a second connection now. */
    private static boolean connectionOpen(Screen screen) {
        return screen instanceof ConnectScreen || screen instanceof ServerReconfigScreen
                || screen instanceof LevelLoadingScreen;
    }

    /** A disconnect always ends on the disconnect screen or the title/server list; anything else is in between. */
    private static boolean connectionGone(Screen screen) {
        return screen instanceof DisconnectedScreen || screen instanceof TitleScreen
                || screen instanceof JoinMultiplayerScreen;
    }

    /** A game message; false hides it (our own /locraw replies). */
    public boolean onChat(String raw) {
        String text = ScreenUtil.cleanName(raw);
        Location parsed = Location.parse(text);
        if (parsed != null && locrawPending) {
            location = parsed;
            locrawPending = false;
            return false;
        }
        if (text.contains("You were spawned in Limbo") || text.startsWith("You are AFK")) {
            location = null;
            locrawPending = false;
            worldSince = 0;
        }
        return true;
    }

    private void connect(Minecraft client, long now) {
        String host = config.server;
        EventLog.info("Connecting to " + host + (backoff.failures() > 0 ? " (attempt " + (backoff.failures() + 1) + ")" : ""));
        state = State.CONNECTING;
        connectStartedAt = now;
        ServerData server = new ServerData("Hypixel", host, ServerData.Type.OTHER);
        // Accept server resource packs up front: SkyBlock offers one, and nobody is there to click the prompt.
        server.setResourcePackStatus(ServerData.ServerPackStatus.ENABLED);
        ConnectScreen.startConnecting(new TitleScreen(), client, ServerAddress.parseString(host), server, false, null);
    }

    private void joined(long now) {
        state = State.JOINING;
        onlineSince = now;
        lastLevel = null;
        location = null;
        joinCommands = 0;
        lastCommandAt = 0;
        sessionEndAt = config.sessionMinutes > 0 ? now + jittered(config.sessionMinutes * 60_000L) : 0;
        EventLog.info("Connected");
    }

    private void inWorld(Minecraft client, long now) {
        if (client.level != lastLevel) {
            lastLevel = client.level;
            worldSince = now;
            location = null;
            locrawPending = false;
        }
        if (locrawPending && now - locrawSentAt > LOCRAW_RETRY_MS) {
            locrawPending = false;
        }
        boolean ask = location == null ? now - worldSince > LOCRAW_DELAY_MS : now - locrawSentAt > LOCRAW_PERIOD_MS;
        if (ask && !locrawPending) {
            locrawPending = true;
            locrawSentAt = now;
            client.player.connection.sendCommand("locraw");
        }
        if (location != null) {
            if (location.skyBlock()) {
                if (state != State.SKYBLOCK) {
                    state = State.SKYBLOCK;
                    backoff.reset();
                    joinCommands = 0;
                    EventLog.info("On " + location.describe());
                }
            } else {
                walkToSkyBlock(client, now);
            }
        }
        if (state == State.SKYBLOCK && ticks % 40 == 0) {
            ScreenUtil.readPurse();
        }
        if (sessionEndAt > 0 && now >= sessionEndAt) {
            pauseUntil = now + jittered(config.pauseMinutes * 60_000L);
            leave(client);
            state = State.PAUSED;
            EventLog.info("Session time over, pausing " + (pauseUntil - now) / 60_000L + " min");
        }
    }

    private void walkToSkyBlock(Minecraft client, long now) {
        State where = location.limbo() ? State.LIMBO : State.JOINING;
        if (state != where) {
            state = where;
            EventLog.info("In " + location.describe());
        }
        if (now - lastCommandAt < COMMAND_GAP_MS) {
            return;
        }
        if (joinCommands >= MAX_JOIN_COMMANDS) {
            String stuckIn = location.describe();
            leave(client);
            lost(client, now, "could not reach SkyBlock from " + stuckIn);
            return;
        }
        String command = location.limbo() ? "lobby" : "skyblock";
        joinCommands++;
        lastCommandAt = now;
        client.player.connection.sendCommand(command);
        EventLog.info("/" + command);
    }

    private void lost(Minecraft client, long now, String reason) {
        lastDisconnect = reason;
        onlineSince = 0;
        location = null;
        String lower = reason.toLowerCase(Locale.ROOT);
        if (lower.contains("logged in from another location")) {
            // Someone else (likely the owner) is playing on this account: don't fight over it.
            state = State.STOPPED;
            EventLog.warn("Disconnected: " + reason + " The account is in use elsewhere; press Start when it is free");
            com.exkor.orion.alert.Alerts.send(com.exkor.orion.alert.Alerts.Topic.DISCONNECT, "Kicked: account in use elsewhere. Bot stopped; press Start when free.");
            return;
        }
        if (lower.contains("invalid session") || lower.contains("failed to verify username")
                || lower.contains("authentication servers")) {
            if (LoginRestarts.allow(OrionConfig.dir().resolve("login-restarts.txt"), now)) {
                // The launcher refreshes the Microsoft login when it starts the game again.
                EventLog.error("Login expired (" + reason + "); restarting the client");
                client.stop();
            } else {
                state = State.STOPPED;
                EventLog.error("Login keeps failing (" + reason + "). Log in again on the server "
                        + "(headlessmc login), then press Start");
            }
            return;
        }
        long wait = backoff.fail();
        if (backoff.failures() > config.maxReconnectFailures) {
            state = State.STOPPED;
            EventLog.error("Disconnected: " + reason + ". Gave up after " + config.maxReconnectFailures
                    + " failed reconnects; press Start to try again");
            return;
        }
        state = State.WAITING;
        nextAttemptAt = now + wait;
        EventLog.warn("Disconnected: " + reason + ". Reconnecting in " + wait / 1000 + " s");
        com.exkor.orion.alert.Alerts.send(com.exkor.orion.alert.Alerts.Topic.DISCONNECT, "Disconnected: " + reason + ". Reconnecting in " + wait / 1000 + " s");
    }

    /** Disconnects on purpose (stop, pause, reconnect), also cancelling a connection still in progress. */
    private void leave(Minecraft client) {
        if (state == State.CONNECTING) {
            cancelJoinUntil = System.currentTimeMillis() + CONNECT_TIMEOUT_MS;
        }
        onlineSince = 0;
        location = null;
        disconnect(client);
    }

    private static void disconnect(Minecraft client) {
        if (client.level != null) {
            client.disconnectFromWorld(Component.literal("Disconnected by Orion"));
        }
        client.gui.setScreen(new TitleScreen());
    }

    private static String reason(Screen screen, String fallback) {
        if (screen instanceof DisconnectedScreen disconnected) {
            String text = ScreenUtil.cleanName(disconnected.getNarrationMessage().getString()).replaceAll("\\s+", " ");
            if (!text.isEmpty()) {
                return text;
            }
        }
        return fallback;
    }

    private static long jittered(long ms) {
        return (long) (ms * (0.9 + ThreadLocalRandom.current().nextDouble() * 0.2));
    }

    private void publish(Minecraft client) {
        String account = client == null || client.getUser() == null ? null : client.getUser().getName();
        String where = switch (state) {
            case STOPPED, WAITING, CONNECTING, PAUSED -> "offline";
            default -> location == null ? "unknown" : location.describe();
        };
        status = new Status(state, where, account, ScreenUtil.lastKnownPurse(), onlineSince,
                state == State.WAITING ? nextAttemptAt : state == State.PAUSED ? pauseUntil : 0,
                backoff.failures(), lastDisconnect, startedAt, config.practiceMode);
    }
}
