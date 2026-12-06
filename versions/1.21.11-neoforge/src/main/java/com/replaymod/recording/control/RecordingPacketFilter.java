package com.replaymod.recording.control;

import com.replaymod.recording.packet.PacketListener;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.network.packet.s2c.common.ServerTransferS2CPacket;
import net.minecraft.network.packet.s2c.play.EnterReconfigurationS2CPacket;
import net.minecraft.network.packet.s2c.play.GameJoinS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.function.Consumer;

/**
 * Ends recordings right before the client switches to another world, and keeps recording control messages out of
 * replays.
 * <p>
 * A world switch is any packet after which the client replaces its {@link ClientWorld}: a respawn into another
 * dimension, a new join (proxy server switch), entering the configuration phase again (proxy server switch) or a
 * transfer to another server. A respawn within the same dimension (e.g. after death) keeps the world and the recording.
 */
public final class RecordingPacketFilter implements PacketListener.InboundPacketFilter {
    private static final Logger LOGGER = LogManager.getLogger("ReplayMod/RecordingControl");

    private final Consumer<PacketListener> onWorldSwitch;

    public RecordingPacketFilter(Consumer<PacketListener> onWorldSwitch) {
        this.onWorldSwitch = onWorldSwitch;
    }

    @Override
    public Verdict inspect(PacketListener listener, Object packet) {
        if (packet instanceof CustomPayloadS2CPacket customPayload
                && RecordingControlPayload.ID.equals(customPayload.payload().getId())) {
            return Verdict.SKIP;
        }
        String worldSwitch = worldSwitch(packet);
        if (worldSwitch != null) {
            LOGGER.info("Stopping recording before world switch: {}", worldSwitch);
            return Verdict.STOP;
        }
        return Verdict.RECORD;
    }

    @Override
    public void stopped(PacketListener listener) {
        onWorldSwitch.accept(listener);
    }

    private static String worldSwitch(Object packet) {
        if (packet instanceof GameJoinS2CPacket) {
            return "join";
        }
        if (packet instanceof EnterReconfigurationS2CPacket) {
            return "reconfiguration";
        }
        if (packet instanceof ServerTransferS2CPacket) {
            return "server transfer";
        }
        if (packet instanceof PlayerRespawnS2CPacket respawn) {
            // Read on the netty thread: the respawn is applied later on the main thread, so this is the current world
            ClientWorld world = MinecraftClient.getInstance().world;
            if (world == null || !world.getRegistryKey().equals(respawn.commonPlayerSpawnInfo().dimension())) {
                return "respawn into " + respawn.commonPlayerSpawnInfo().dimension().getValue();
            }
        }
        return null;
    }
}
