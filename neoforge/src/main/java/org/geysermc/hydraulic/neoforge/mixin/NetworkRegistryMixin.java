package org.geysermc.hydraulic.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerCommonPacketListener;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.geysermc.geyser.api.GeyserApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets Geyser (Bedrock) players through NeoForge's channel negotiation.
 * <p>
 * Geyser connects to the Java server as a vanilla client. As soon as any mod registers a
 * required payload channel (e.g. Farmer's Delight), NeoForge disconnects vanilla clients with
 * "server is running NeoForge, but you are not". Backported from upstream 1ebc510 for
 * NeoForge 21.1: targets are pinned to the <b>server</b> overloads by full descriptor, since
 * 21.1 also has client-side overloads with the same names, and 1.21.1 uses
 * {@code GameProfile#getId()}.
 */
@Mixin(NetworkRegistry.class)
public class NetworkRegistryMixin {
    @ModifyExpressionValue(
            method = {
                "initializeNeoForgeConnection(Lnet/minecraft/network/protocol/configuration/ServerConfigurationPacketListener;Ljava/util/Map;)V",
                "initializeOtherConnection(Lnet/minecraft/network/protocol/configuration/ServerConfigurationPacketListener;)Z"
            },
            at = @At(value = "INVOKE", target = "Lnet/neoforged/neoforge/network/negotiation/NegotiationResult;success()Z")
    )
    private static boolean hydraulic$allowBedrock(boolean success, @Local(argsOnly = true) ServerConfigurationPacketListener listener) {
        return success || hydraulic$isBedrockPlayer(listener);
    }

    @Inject(
            method = "checkPacket(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/protocol/common/ServerCommonPacketListener;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void hydraulic$skipChannelCheckForBedrock(Packet<?> packet, ServerCommonPacketListener listener, CallbackInfo ci) {
        // Modded payloads to a Bedrock player are harmless (Geyser ignores unknown channels);
        // NeoForge would otherwise throw because the channel was never negotiated.
        if (hydraulic$isBedrockPlayer(listener)) {
            ci.cancel();
        }
    }

    @Unique
    private static boolean hydraulic$isBedrockPlayer(ServerCommonPacketListener listener) {
        return listener instanceof ServerCommonPacketListenerImpl impl
                && impl.getOwner() != null
                && GeyserApi.api().isBedrockPlayer(impl.getOwner().getId());
    }
}
