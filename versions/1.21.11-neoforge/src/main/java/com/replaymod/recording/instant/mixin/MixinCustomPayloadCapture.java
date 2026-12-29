package com.replaymod.recording.instant.mixin;

import com.replaymod.recording.instant.HeyPixelFashionCapture;
import com.replaymod.recording.instant.TaczBridgeCapture;
import net.minecraft.client.network.ClientCommonNetworkHandler;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommonNetworkHandler.class)
public abstract class MixinCustomPayloadCapture {
    // At the head, where every packet comes by on the connection's event loop, in the order of arrival
    @Inject(method = "onCustomPayload(Lnet/minecraft/network/packet/s2c/common/CustomPayloadS2CPacket;)V", at = @At("HEAD"))
    private void replaymod$captureCustomPayload(CustomPayloadS2CPacket packet, CallbackInfo ci) {
        ClientConnection connection = ((ClientCommonNetworkHandlerAccessor) this).replaymod$getConnection();
        TaczBridgeCapture.onCustomPayload(connection, packet);
        HeyPixelFashionCapture.onCustomPayload(connection, packet);
    }
}
