package com.exkor.orion;

import com.exkor.orion.api.ApiToken;
import com.exkor.orion.api.ControlApi;
import com.exkor.orion.data.NeuRepo;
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
    private static ControlApi api;

    @Override
    public void onInitializeClient() {
        OrionConfig config = OrionConfig.load();
        session = new Session(config);
        try {
            api = new ControlApi(config, session, ApiToken.loadOrCreate(OrionConfig.dir().resolve("token.txt")));
            api.start();
            ClientLifecycleEvents.CLIENT_STOPPING.register(client -> api.stop());
        } catch (Exception e) {
            EventLog.error("Control API disabled: " + e);
        }
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            session.tick(client);
            SelfTest.onTick(client);
        });
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> overlay || session.onChat(message.getString()));
        Thread.startVirtualThread(NeuRepo::ensure);
        EventLog.info("Orion loaded" + (config.autoConnect ? ", connecting to " + config.server : ""));
    }

    public static Session session() {
        return session;
    }

    static ControlApi api() {
        return api;
    }
}
