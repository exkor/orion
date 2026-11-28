package com.exkor.orion.mixin;

import com.exkor.orion.OrionClient;
import com.exkor.orion.ui.SignInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fills a pending {@link SignInput} into the sign editor that opens, then closes that editor to submit it. */
@Mixin(LocalPlayer.class)
public class SignFillMixin {
    @Inject(method = "openTextEdit", at = @At("HEAD"))
    private void orionFillSign(SignBlockEntity sign, boolean front, CallbackInfo ci) {
        String text = SignInput.takeIfFresh(10_000L);
        if (text == null) {
            return;
        }
        long closeDelay = SignInput.closeDelayMs();
        Minecraft client = Minecraft.getInstance();
        try {
            Component[] lines = {Component.literal(text), Component.empty(), Component.empty(), Component.empty()};
            sign.updateText(signText -> new SignText(lines, lines, signText.getColor(), signText.hasGlowingText()), front);
        } catch (RuntimeException e) {
            OrionClient.LOG.warn("Could not fill sign", e);
            return;
        }
        Thread.startVirtualThread(() -> {
            try {
                Thread.sleep(closeDelay);
            } catch (InterruptedException e) {
                return;
            }
            client.execute(() -> {
                Screen screen = client.gui.screen();
                if (screen instanceof AbstractSignEditScreen) {
                    screen.onClose();
                }
            });
        });
    }
}
