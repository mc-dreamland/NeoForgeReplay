package com.replaymod.recording.instant.mixin;

import com.replaymod.recording.instant.TaczBridgeCapture;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.GameJoinS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public abstract class MixinTaczBridgeJoin {
    // At the head, where every packet comes by on the connection's event loop, in the order of arrival
    @Inject(method = "onGameJoin", at = @At("HEAD"))
    private void replaymod$resetTaczBridgeCapture(GameJoinS2CPacket packet, CallbackInfo ci) {
        TaczBridgeCapture.onGameJoin(((ClientCommonNetworkHandlerAccessor) this).replaymod$getConnection());
    }
}
