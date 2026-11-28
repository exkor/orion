package com.exkor.orion.flip;

import CoflCore.CoflCore;
import CoflCore.CoflSkyCommand;
import CoflCore.commands.Command;
import CoflCore.commands.CommandType;
import CoflCore.commands.models.ChatMessageData;
import CoflCore.events.OnChatMessageReceive;
import CoflCore.events.OnCloseGUI;
import CoflCore.events.OnCountdownReceive;
import CoflCore.events.OnExecuteCommand;
import CoflCore.events.OnFlipReceive;
import CoflCore.events.OnGetInventory;
import CoflCore.events.OnHighlightBlocks;
import CoflCore.events.OnLoggedIn;
import CoflCore.events.OnModChatMessage;
import CoflCore.events.OnModRequestReceive;
import CoflCore.events.OnOpenAuctionGUI;
import CoflCore.events.OnOpenUrlReceive;
import CoflCore.events.OnPlaySoundReceive;
import CoflCore.events.OnSettingsReceive;
import CoflCore.events.OnWriteToChatReceive;
import CoflCore.events.ReceiveCommand;
import CoflCore.network.WSClientWrapper;
import com.exkor.orion.EventLog;
import com.exkor.orion.OrionClient;
import org.greenrobot.eventbus.Subscribe;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Flips from Coflnet through its client library, logged in as the player. Coflnet's requests to open auctions or run
 * commands are only logged: buying is Orion's own decision.
 */
public final class CoflnetSource implements FlipSource {
    private final Rules rules;
    private final Consumer<Flip> onFlip;
    private volatile String username;
    private volatile boolean loggedIn;
    private volatile boolean configured;
    private volatile String loginLink;
    private volatile String lastMessage;
    private volatile int flipsLogged;

    public CoflnetSource(Path configDir, Rules rules, Consumer<Flip> onFlip) {
        this.rules = rules;
        this.onFlip = onFlip;
        CoflCore core = new CoflCore();
        core.init(configDir);
        core.registerEventFile(new Events());
    }

    /** One start or stop at a time; ticks keep asking until the socket state changes. */
    private final AtomicBoolean busy = new AtomicBoolean();

    @Override
    public void start(String username) {
        if (connected() || !busy.compareAndSet(false, true)) {
            return;
        }
        this.username = username;
        configured = false;
        Thread.ofVirtual().name("coflnet-start").start(() -> {
            try {
                CoflSkyCommand.start(username);
                EventLog.info("Coflnet: connecting as " + username);
            } catch (RuntimeException e) {
                EventLog.error("Coflnet could not start: " + e);
            } finally {
                busy.set(false);
            }
        });
    }

    @Override
    public void stop() {
        if (!connected() || !busy.compareAndSet(false, true)) {
            return;
        }
        loggedIn = false;
        Thread.ofVirtual().name("coflnet-stop").start(() -> {
            try {
                CoflSkyCommand.stop();
                EventLog.info("Coflnet: disconnected");
            } catch (RuntimeException e) {
                OrionClient.LOG.warn("Coflnet stop failed", e);
            } finally {
                busy.set(false);
            }
        });
    }

    /**
     * Game shutdown: closes the socket and the library's flip-store timer. That timer is not a daemon thread and
     * the library never cancels it, so the game could not exit otherwise.
     */
    @Override
    public void shutdown() {
        try {
            if (connected()) {
                CoflSkyCommand.stop();
            }
            if (CoflCore.flipHandler != null && CoflCore.flipHandler.fds != null) {
                java.lang.reflect.Field timer = CoflCore.flipHandler.fds.getClass().getDeclaredField("t");
                timer.setAccessible(true);
                if (timer.get(CoflCore.flipHandler.fds) instanceof java.util.Timer t) {
                    t.cancel();
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            OrionClient.LOG.warn("Coflnet shutdown incomplete", e);
        }
    }

    @Override
    public boolean connected() {
        WSClientWrapper wrapper = CoflCore.Wrapper;
        return wrapper != null && wrapper.isRunning;
    }

    @Override
    public Status status() {
        boolean connected = connected();
        return new Status("Coflnet", connected, connected && loggedIn, loggedIn ? null : loginLink, lastMessage);
    }

    @Override
    public void updateScoreboard(List<String> lines) {
        WSClientWrapper wrapper = CoflCore.Wrapper;
        if (wrapper != null && wrapper.isRunning && !lines.isEmpty()) {
            wrapper.SendMessage(new Command<>(CommandType.uploadScoreboard, lines.toArray(String[]::new)));
        }
    }

    @Override
    public synchronized void reconfigure() {
        configured = false;
        if (connected() && loggedIn) {
            configure();
        }
    }

    /**
     * Turns Coflnet's flipper on (it is off for new accounts) and lets it pre-filter with Orion's rules, so it does
     * not hide flips Orion would take (its own default asks for 20% profit). Once per connection.
     */
    private synchronized void configure() {
        if (configured || username == null) {
            return;
        }
        configured = true;
        String[][] commands = {
                {"flip", "always"},
                {"set", "minProfit", String.valueOf(rules.minProfit)},
                {"set", "minProfitPercent", String.valueOf((long) Math.floor(rules.minProfitPercent))},
                {"set", "maxCost", String.valueOf(rules.maxPrice)},
                {"set", "minVolume", String.valueOf(rules.minVolume)},
                {"set", "onlyBin", "true"},
                {"set", "showvolume", "true"},
        };
        Thread.ofVirtual().name("coflnet-config").start(() -> {
            for (String[] command : commands) {
                try {
                    CoflSkyCommand.processCommand(command, username);
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    return;
                } catch (RuntimeException e) {
                    OrionClient.LOG.warn("Coflnet command {} failed", String.join(" ", command), e);
                }
            }
            EventLog.info("Coflnet: flips on, filters set to min " + DecisionEngine.coins(rules.minProfit)
                    + " / " + rules.minProfitPercent + "%, max cost " + DecisionEngine.coins(rules.maxPrice));
        });
    }

    /** Adds the auction's own price, tag and name; on the caller's thread (one HTTP request). */
    static Flip withAuction(Flip flip) {
        try {
            CoflnetApi.Auction a = CoflnetApi.auction(flip.auctionId());
            if (a == null) {
                return flip;
            }
            return flip.withAuction(a.itemName() == null ? flip.itemName() : a.itemName(), a.tag(), a.startingBid(), a.bin());
        } catch (java.io.IOException | RuntimeException e) {
            OrionClient.LOG.warn("Auction {} not loaded: {}", flip.auctionId(), e.toString());
            return flip;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return flip;
        }
    }

    private void message(ChatMessageData[] parts) {
        if (parts == null || parts.length == 0) {
            return;
        }
        StringBuilder text = new StringBuilder();
        String link = null;
        for (ChatMessageData part : parts) {
            if (part == null) {
                continue;
            }
            if (part.Text != null) {
                text.append(part.Text);
            }
            if (link == null && isCoflnetUrl(part.OnClick)) {
                link = part.OnClick;
            }
        }
        String clean = FlipParser.strip(text.toString());
        if (clean.isEmpty()) {
            return;
        }
        lastMessage = clean;
        if (link != null && !loggedIn && looksLikeLogin(clean, link)) {
            loginLink = link;
            EventLog.warn("Coflnet login needed: open the link on the status page");
            com.exkor.orion.alert.Alerts.send(com.exkor.orion.alert.Alerts.Topic.LOGIN, "Coflnet needs a login: open the link on the status page.");
        }
        OrionClient.LOG.info("[Coflnet] {}", clean);
    }

    static boolean isCoflnetUrl(String url) {
        if (url == null || !url.startsWith("https://")) {
            return false;
        }
        try {
            String host = URI.create(url).getHost();
            return host != null && (host.equals("coflnet.com") || host.endsWith(".coflnet.com"));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean looksLikeLogin(String text, String link) {
        String t = text.toLowerCase(Locale.ROOT);
        return t.contains("login") || t.contains("log in") || t.contains("verify") || link.contains("auth");
    }

    /** CoflCore posts these on its socket thread. Unused events still need a subscriber or EventBus logs them. */
    public final class Events {
        /** Flips are read from the raw message (see {@link CoflnetFlips}); this typed event is ignored. */
        @Subscribe
        public void onFlip(OnFlipReceive event) {}

        @Subscribe
        public void onCommand(ReceiveCommand event) {
            if (event.command == null || event.command.getType() != CommandType.Flip || event.command.getData() == null) {
                return;
            }
            String json = event.command.getData();
            long now = System.currentTimeMillis();
            Thread.ofVirtual().name("coflnet-flip").start(() -> {
                try {
                    if (flipsLogged < 3) {
                        flipsLogged++;
                        OrionClient.LOG.info("Coflnet flip fields: {}", CoflnetFlips.fieldNames(json));
                    }
                    Flip flip = CoflnetFlips.parse(json, now);
                    if (flip != null) {
                        onFlip.accept(flip.price() > 0 ? flip : withAuction(flip));
                    }
                } catch (RuntimeException e) {
                    OrionClient.LOG.warn("Flip handling failed: {}", json.length() > 300 ? json.substring(0, 300) : json, e);
                }
            });
        }

        @Subscribe
        public void onLoggedIn(OnLoggedIn event) {
            if (!loggedIn) {
                EventLog.info("Coflnet: logged in");
            }
            loggedIn = true;
            loginLink = null;
            configure();
        }

        @Subscribe
        public void onChat(OnChatMessageReceive event) {
            message(event.ChatMessages);
        }

        @Subscribe
        public void onWriteToChat(OnWriteToChatReceive event) {
            message(new ChatMessageData[]{event.ChatMessage});
        }

        @Subscribe
        public void onModChat(OnModChatMessage event) {
            message(new ChatMessageData[]{new ChatMessageData(event.message, null, null)});
        }

        @Subscribe
        public void onOpenUrl(OnOpenUrlReceive event) {
            if (isCoflnetUrl(event.url) && !loggedIn) {
                loginLink = event.url;
                EventLog.warn("Coflnet login needed: open the link on the status page");
            }
        }

        @Subscribe
        public void onExecute(OnExecuteCommand event) {
            OrionClient.LOG.info("[Coflnet] asked to run '{}' - ignored", event.Command);
        }

        @Subscribe
        public void onOpenAuction(OnOpenAuctionGUI event) {
            OrionClient.LOG.info("[Coflnet] asked to open an auction - ignored");
        }

        @Subscribe
        public void onSound(OnPlaySoundReceive event) {}

        @Subscribe
        public void onCountdown(OnCountdownReceive event) {}

        @Subscribe
        public void onSettings(OnSettingsReceive event) {}

        @Subscribe
        public void onCloseGui(OnCloseGUI event) {}

        @Subscribe
        public void onGetInventory(OnGetInventory event) {}

        @Subscribe
        public void onHighlight(OnHighlightBlocks event) {}

        @Subscribe
        public void onModRequest(OnModRequestReceive event) {}
    }
}
