package org.geysermc.hydraulic.neoforge.mixin;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.neoforged.neoforge.network.configuration.CheckExtensibleEnums;
import org.geysermc.geyser.api.GeyserApi;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * NeoForge 21.1 disconnects vanilla-type clients ("This server does not support vanilla
 * clients as it has extended enums used in clientbound networking") as soon as any mod
 * extends a networked enum. Geyser connects as a vanilla client, so on a real modpack every
 * Bedrock player would be kicked during configuration. Skip the check for Bedrock players
 * only; Java clients still go through it unchanged.
 * <p>
 * Known limitation: if the server later sends one of the extended enum values to a Bedrock
 * player, Geyser will see an ordinal it does not know. That is a per-feature translation
 * problem, not a login one.
 */
@Mixin(CheckExtensibleEnums.class)
public class CheckExtensibleEnumsMixin {
    @Shadow @Final private ServerConfigurationPacketListener listener;

    @Inject(method = "start", at = @At("HEAD"), cancellable = true)
    private void hydraulic$skipForBedrock(Consumer<Packet<?>> sender, CallbackInfo ci) {
        if (this.listener instanceof ServerCommonPacketListenerImpl impl
                && impl.getOwner() != null
                && GeyserApi.api().isBedrockPlayer(impl.getOwner().getId())) {
            this.listener.finishCurrentTask(CheckExtensibleEnums.TYPE);
            ci.cancel();
        }
    }
}
