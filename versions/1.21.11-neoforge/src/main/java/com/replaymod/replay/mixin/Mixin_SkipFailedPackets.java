package com.replaymod.replay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.replaymod.recording.mixin.NetworkManagerAccessor;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientCommonNetworkHandler;
import net.minecraft.client.network.ClientConnectionState;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.PacketType;
import net.minecraft.network.packet.s2c.play.GameJoinS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import net.minecraft.util.crash.CrashException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.HashSet;
import java.util.Set;

/**
 * Skips packets of a replay which fail to be applied, where MC would disconnect and thereby end the replay.
 *
 * <p>Recordings start mid-session, so they may update things whose creation they do not contain. Live connections
 * keep MC's behavior.</p>
 */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class Mixin_SkipFailedPackets extends ClientCommonNetworkHandler {
    @Unique
    private static final Logger replaymod$LOGGER = LogManager.getLogger("ReplayMod/SkipFailedPackets");

    /** Types of which a failure has been logged in full; the same one tends to repeat many times over. */
    @Unique
    private final Set<PacketType<?>> replaymod$failedTypes = new HashSet<>();

    protected Mixin_SkipFailedPackets(MinecraftClient client, ClientConnection connection, ClientConnectionState state) {
        super(client, connection, state);
    }

    @Override
    public void onPacketException(Packet packet, Exception exception) {
        if (!replaymod$skip(packet, exception)) {
            super.onPacketException(packet, exception);
        }
    }

    /** Has a failing packet not take the remainder of its bundle with it. */
    @WrapOperation(method = "onBundle", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/packet/Packet;apply(Lnet/minecraft/network/listener/PacketListener;)V"))
    private void replaymod$applyBundled(Packet<?> packet, PacketListener listener, Operation<Void> original) {
        try {
            original.call(packet, listener);
        } catch (Exception e) {
            if (!replaymod$skip(packet, e)) {
                throw e;
            }
        }
    }

    @Unique
    private boolean replaymod$skip(Packet<?> packet, Exception exception) {
        if (!(((NetworkManagerAccessor) connection).getChannel() instanceof EmbeddedChannel)) {
            return false; // not a replay
        }
        if (packet instanceof GameJoinS2CPacket || packet instanceof PlayerRespawnS2CPacket
                || packet.transitionsNetworkState()) {
            return false; // there is no usable world without these
        }
        if (exception instanceof CrashException && exception.getCause() instanceof OutOfMemoryError) {
            return false;
        }
        if (replaymod$failedTypes.add(packet.getPacketType())) {
            replaymod$LOGGER.error("Skipping replay packet {} which failed to apply, further ones of its type are only logged at debug level",
                    packet.getPacketType(), exception);
        } else {
            replaymod$LOGGER.debug("Skipping replay packet {} which failed to apply", packet.getPacketType(), exception);
        }
        return true;
    }
}
