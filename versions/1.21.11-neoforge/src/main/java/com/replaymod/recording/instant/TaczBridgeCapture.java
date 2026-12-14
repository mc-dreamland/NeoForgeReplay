package com.replaymod.recording.instant;

import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.replaymod.recording.mixin.NetworkManagerAccessor;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.AttributeKey;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.util.Identifier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps what TACZ has been told by a Paper server since joining it, for recordings started later on.
 *
 * <p>On such a server TACZ takes the server's items for guns only once the server has greeted it, sent its gun pack
 * and given the go-ahead. That happens once, right after joining, and TACZ forgets all of it whenever the client joins
 * anew, as it does at the start of every replay. A replay which lacks these messages therefore shows plain items in
 * place of guns. The most recent state of each entity's gun is kept as well, as it is only sent again once it
 * changes.</p>
 *
 * <p>TACZ is no dependency and need not be installed, its messages are JSON on a plugin channel. An instance belongs
 * to one connection and is accessed on the event loop of that connection only.</p>
 */
public final class TaczBridgeCapture {
    private static final Logger LOGGER = LogManager.getLogger("ReplayMod/InstantRecording");
    private static final Identifier CHANNEL = Identifier.of("tacz", "paper");
    private static final AttributeKey<TaczBridgeCapture> ATTR = AttributeKey.valueOf("replaymod_tacz_bridge_capture");
    /** The greeting, a pack of at most 128 parts and the go-ahead, with some room to spare. */
    private static final int MAX_HANDSHAKE_MESSAGES = 160;
    private static final int MAX_STATES = 1024;
    /** How to get at the bytes of TACZ's payload, {@code null} for whatever else may come by on its channel. */
    private static final ClassValue<Method> MESSAGE_ACCESSOR = new ClassValue<Method>() {
        @Override
        protected Method computeValue(Class<?> type) {
            if (type.isRecord()) {
                for (RecordComponent component : type.getRecordComponents()) {
                    if (component.getType() == byte[].class) {
                        return component.getAccessor();
                    }
                }
            }
            return null;
        }
    };

    private final List<Packet<?>> handshake = new ArrayList<>();
    private boolean ready;
    /** By entity id, least recently updated first. */
    private final LinkedHashMap<Integer, Packet<?>> states = new LinkedHashMap<>();

    /**
     * What a recording has to begin with for TACZ to end up as it is now.
     *
     * @param handshake in the order received
     * @param states by entity id, for as far as these entities are still around
     */
    public record Snapshot(List<Packet<?>> handshake, Map<Integer, Packet<?>> states) {
        private static final Snapshot EMPTY = new Snapshot(List.of(), Map.of());
    }

    TaczBridgeCapture() {
    }

    /** To be called with every custom payload packet as it arrives. */
    public static void onCustomPayload(ClientConnection connection, CustomPayloadS2CPacket packet) {
        CustomPayload payload = packet.payload();
        if (!CHANNEL.equals(payload.getId().id())) {
            return;
        }
        Channel channel = channelOnEventLoop(connection);
        if (channel == null) {
            return;
        }
        byte[] message = message(payload);
        if (message == null) {
            return;
        }
        TaczBridgeCapture capture = channel.attr(ATTR).get();
        if (capture == null) {
            capture = new TaczBridgeCapture();
            channel.attr(ATTR).set(capture);
        }
        capture.accept(packet, message);
    }

    /** To be called when the client is about to join a world, which is where TACZ starts over. */
    public static void onGameJoin(ClientConnection connection) {
        Channel channel = channelOnEventLoop(connection);
        TaczBridgeCapture capture = channel == null ? null : channel.attr(ATTR).get();
        if (capture != null) {
            capture.clear();
        }
    }

    /** To be called on the connection's event loop. */
    public static Snapshot snapshot(ClientConnection connection) {
        Channel channel = channelOnEventLoop(connection);
        TaczBridgeCapture capture = channel == null ? null : channel.attr(ATTR).get();
        return capture == null ? Snapshot.EMPTY : capture.snapshot();
    }

    /**
     * @return the channel of the given connection, or {@code null} if this is not its event loop, as is the case when
     * a packet comes by again on the main thread, or if it is the connection of a replay
     */
    private static Channel channelOnEventLoop(ClientConnection connection) {
        Channel channel = ((NetworkManagerAccessor) connection).getChannel();
        if (channel == null || channel instanceof EmbeddedChannel || !channel.eventLoop().inEventLoop()) {
            return null;
        }
        return channel;
    }

    private static byte[] message(CustomPayload payload) {
        Method accessor = MESSAGE_ACCESSOR.get(payload.getClass());
        if (accessor == null) {
            return null;
        }
        try {
            return (byte[]) accessor.invoke(payload);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.debug("Cannot read TACZ bridge message", e);
            return null;
        }
    }

    void accept(Packet<?> packet, byte[] message) {
        try {
            String json = new String(message, StandardCharsets.UTF_8);
            String type = typeOf(json);
            if (type == null) {
                throw new IOException("Message without type");
            }
            switch (type) {
                case "welcome":
                    clear();
                    handshake.add(packet);
                    break;
                case "pack":
                case "ready":
                    if (!handshake.isEmpty() && handshake.size() < MAX_HANDSHAKE_MESSAGES) {
                        handshake.add(packet);
                        if (type.equals("ready")) {
                            ready = true;
                            LOGGER.info("Keeping TACZ's bridge handshake of {} messages for recordings", handshake.size());
                        }
                    }
                    break;
                case "state":
                    if (ready) {
                        int entityId = JsonParser.parseString(json).getAsJsonObject()
                                .getAsJsonObject("data").get("entity").getAsInt();
                        states.remove(entityId);
                        states.put(entityId, packet);
                        if (states.size() > MAX_STATES) {
                            Iterator<Integer> leastRecent = states.keySet().iterator();
                            leastRecent.next();
                            leastRecent.remove();
                        }
                    }
                    break;
                case "goodbye":
                    clear();
                    break;
                default:
                    break;
            }
        } catch (IOException | RuntimeException e) {
            // TACZ gives up on the server for the rest of the session once it fails to make sense of a message
            clear();
        }
    }

    /** Stops as soon as the type is known, which with TACZ's servers is before the bulk of the message. */
    private static String typeOf(String json) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.beginObject();
            while (reader.hasNext()) {
                if (reader.nextName().equals("type")) {
                    return reader.nextString();
                }
                reader.skipValue();
            }
            return null;
        }
    }

    void clear() {
        handshake.clear();
        ready = false;
        states.clear();
    }

    Snapshot snapshot() {
        return new Snapshot(new ArrayList<>(handshake), new LinkedHashMap<>(states));
    }
}
