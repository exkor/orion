package com.exkor.orion;

import com.exkor.orion.data.NeuRepo;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class OrionClient implements ClientModInitializer {
    public static final String MOD_ID = "orion";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(SelfTest::onTick);
        Thread.startVirtualThread(NeuRepo::ensure);
        LOG.info("Orion loaded");
    }
}
