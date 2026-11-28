package com.exkor.orion;

import com.exkor.orion.api.ApiToken;
import com.exkor.orion.api.ControlApi;
import com.exkor.orion.buy.Buyer;
import com.exkor.orion.buy.Purchases;
import com.exkor.orion.cookie.CookieKeeper;
import com.exkor.orion.data.NeuRepo;
import com.exkor.orion.flip.Flipper;
import com.exkor.orion.session.Session;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class OrionClient implements ClientModInitializer {
    public static final String MOD_ID = "orion";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    private static Session session;
    private static Flipper flipper;
    private static ControlApi api;

    @Override
    public void onInitializeClient() {
        OrionConfig config = OrionConfig.load();
        session = new Session(config);
        Purchases purchases = new Purchases(OrionConfig.dir().resolve("purchases.json"));
        Buyer buyer = new Buyer(config, purchases);
        flipper = new Flipper(config, OrionConfig.dir().resolve("coflnet"), buyer, purchases);
        CookieKeeper cookie = new CookieKeeper(config);
        try {
            api = new ControlApi(config, session, flipper, buyer, cookie, ApiToken.loadOrCreate(OrionConfig.dir().resolve("token.txt")));
            api.start();
        } catch (Exception e) {
            EventLog.error("Control API disabled: " + e);
        }
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            flipper.shutdown();
            if (api != null) {
                api.stop();
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            session.tick(client);
            Session.State state = session.status().state();
            buyer.setState(state);
            flipper.tick(client, state);
            cookie.tick(state);
            SelfTest.onTick(client);
        });
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
            if (overlay) {
                return true;
            }
            String text = message.getString();
            String plain = text.replaceAll("§.", "").trim();
            cookie.onChat(plain);
            buyer.onChat(plain);
            return session.onChat(text);
        });
        Thread.startVirtualThread(NeuRepo::ensure);
        EventLog.info("Orion loaded" + (config.autoConnect ? ", connecting to " + config.server : "")
                + (config.practiceMode ? " (practice mode)" : ""));
    }

    public static Session session() {
        return session;
    }

    static ControlApi api() {
        return api;
    }
}
