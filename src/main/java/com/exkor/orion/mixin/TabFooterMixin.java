package com.exkor.orion.mixin;

import com.exkor.orion.ui.TabList;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerTabOverlay.class)
public class TabFooterMixin {
    @Inject(method = "setFooter", at = @At("HEAD"))
    private void orionFooter(Component footer, CallbackInfo ci) {
        TabList.setFooter(footer == null ? "" : footer.getString());
    }
}
