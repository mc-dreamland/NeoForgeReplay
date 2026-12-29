package com.replaymod.recording.instant;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.channel.Channel;
import io.netty.util.AttributeKey;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.util.Identifier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.zip.InflaterInputStream;

/**
 * Keeps what HeyPixel has been told about the fashion players wear (wings, backpacks, hats, ...), for recordings
 * started later on.
 *
 * <p>The server sends the fashion of everyone online once, right after joining, and that of a single player whenever
 * it changes. A replay which lacks these messages shows the players without any. Every message has all of what a
 * player wears, so the most recent one for each player is all it takes.</p>
 *
 * <p>These are not forgotten when joining another world, as HeyPixel does not either. HeyPixel is no dependency and
 * need not be installed. An instance belongs to one connection and is accessed on the event loop of that connection
 * only.</p>
 */
public final class HeyPixelFashionCapture {
    private static final Logger LOGGER = LogManager.getLogger("ReplayMod/InstantRecording");
    private static final Identifier CHANNEL = Identifier.of("heypixel", "s2cevent");
    private static final AttributeKey<HeyPixelFashionCapture> ATTR =
            AttributeKey.valueOf("replaymod_heypixel_fashion_capture");

    /** First byte of a message, followed by JSON. */
    private static final int JSON_MESSAGE = 233;
    /** First byte of a message, followed by the id of the packet and its content. */
    private static final int CUSTOM_PACKET = 250;
    private static final int PLAYER_FASHION_PACKET = 119;
    private static final String PLAYER_FASHION_EVENT = "sendPlayersFashionEquipInfoToPlayer";

    /** What a part of a message too large to be sent at once begins with, in place of the above. */
    private static final int FRAGMENT = Integer.MAX_VALUE;
    /** Marker, protocol version, id of the message, its total length, index of the part, their count and its length. */
    private static final int FRAGMENT_HEADER_SIZE = 7 * Integer.BYTES;
    private static final int MAX_MESSAGE_SIZE = 16 * 1024 * 1024;
    private static final int MAX_INCOMPLETE_MESSAGES = 8;

    /** As many as HeyPixel keeps. */
    private static final int MAX_PLAYERS = 1000;

    /** How to get at the bytes of HeyPixel's payload, {@code null} for whatever else may come by on its channel. */
    private static final ClassValue<Method> MESSAGE_ACCESSOR = new ClassValue<Method>() {
        @Override
        protected Method computeValue(Class<?> type) {
            // It is a record, though its obfuscation does away with what would tell so
            for (Method method : type.getMethods()) {
                if (method.getReturnType() == byte[].class && method.getParameterCount() == 0) {
                    return method;
                }
            }
            return null;
        }
    };

    /** The message with the most recent fashion of each player by their uuid, least recently updated first. */
    private final LinkedHashMap<String, Message> players = new LinkedHashMap<>();
    private final LinkedHashMap<Integer, Incomplete> incomplete = new LinkedHashMap<>();

    HeyPixelFashionCapture() {
    }

    /** The packets a message arrived in. */
    private record Message(List<Packet<?>> packets) {
        // Only ever to be told apart by identity
        @Override
        public boolean equals(Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }
    }

    private static final class Incomplete {
        private final byte[] content;
        private final Packet<?>[] packets;
        private int missing;

        private Incomplete(int length, int count) {
            this.content = new byte[length];
            this.packets = new Packet<?>[count];
            this.missing = count;
        }
    }

    /** To be called with every custom payload packet as it arrives. */
    public static void onCustomPayload(ClientConnection connection, CustomPayloadS2CPacket packet) {
        CustomPayload payload = packet.payload();
        if (!CHANNEL.equals(payload.getId().id())) {
            return;
        }
        Channel channel = TaczBridgeCapture.channelOnEventLoop(connection);
        Method accessor = channel == null ? null : MESSAGE_ACCESSOR.get(payload.getClass());
        if (accessor == null) {
            return;
        }
        byte[] message;
        try {
            message = (byte[]) accessor.invoke(payload);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.debug("Cannot read HeyPixel message", e);
            return;
        }
        HeyPixelFashionCapture capture = channel.attr(ATTR).get();
        if (capture == null) {
            capture = new HeyPixelFashionCapture();
            channel.attr(ATTR).set(capture);
        }
        capture.accept(packet, message);
    }

    /**
     * What a recording has to have for HeyPixel to know of the fashion it knows of now, in the order received.
     * To be called on the connection's event loop.
     */
    public static List<Packet<?>> snapshot(ClientConnection connection) {
        Channel channel = TaczBridgeCapture.channelOnEventLoop(connection);
        HeyPixelFashionCapture capture = channel == null ? null : channel.attr(ATTR).get();
        return capture == null ? List.of() : capture.snapshot();
    }

    void accept(Packet<?> packet, byte[] message) {
        try {
            if (message.length >= FRAGMENT_HEADER_SIZE && ByteBuffer.wrap(message).getInt() == FRAGMENT) {
                acceptFragment(packet, ByteBuffer.wrap(message));
            } else {
                acceptMessage(List.of(packet), message);
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Cannot make sense of HeyPixel message", e);
        }
    }

    private void acceptFragment(Packet<?> packet, ByteBuffer fragment) throws IOException {
        fragment.position(2 * Integer.BYTES);
        int id = fragment.getInt();
        int totalLength = fragment.getInt();
        int index = fragment.getInt();
        int count = fragment.getInt();
        int length = fragment.getInt();
        if (totalLength <= 0 || totalLength > MAX_MESSAGE_SIZE || count <= 0 || count > totalLength
                || index < 0 || index >= count || length != fragment.remaining()) {
            throw new IOException("Invalid fragment");
        }

        Incomplete message = incomplete.get(id);
        if (message == null || message.content.length != totalLength || message.packets.length != count) {
            message = new Incomplete(totalLength, count);
            incomplete.remove(id);
            incomplete.put(id, message);
            if (incomplete.size() > MAX_INCOMPLETE_MESSAGES) {
                removeEldest(incomplete);
            }
        }
        if (message.packets[index] != null) {
            return;
        }
        // All but the last one are of the same length
        int offset = index == count - 1 ? totalLength - length : index * length;
        fragment.get(message.content, offset, length);
        message.packets[index] = packet;
        if (--message.missing == 0) {
            incomplete.remove(id);
            acceptMessage(List.of(message.packets), message.content);
        }
    }

    private void acceptMessage(List<Packet<?>> packets, byte[] content) throws IOException {
        JsonObject fashion = fashionByPlayer(content);
        if (fashion == null) {
            return;
        }
        Message message = new Message(packets);
        for (Map.Entry<String, JsonElement> entry : fashion.entrySet()) {
            if (!entry.getValue().isJsonObject()) {
                continue;
            }
            JsonElement uuid = entry.getValue().getAsJsonObject().get("uuid");
            if (uuid == null) {
                continue; // NPCs of Bedrock players, HeyPixel ignores those as well
            }
            players.remove(uuid.getAsString());
            players.put(uuid.getAsString(), message);
            if (players.size() > MAX_PLAYERS) {
                removeEldest(players);
            }
        }
    }

    /** @return {@code null} if the message is about something else */
    private static JsonObject fashionByPlayer(byte[] message) throws IOException {
        if (message.length == 0) {
            return null;
        }
        switch (message[0] & 0xff) {
            case JSON_MESSAGE: {
                String json = new String(message, 1, message.length - 1, StandardCharsets.UTF_8);
                if (!json.contains(PLAYER_FASHION_EVENT)) {
                    return null; // no need to parse it
                }
                JsonObject root = JsonParser.parseString(json).getAsJsonObject();
                return PLAYER_FASHION_EVENT.equals(root.get("event").getAsString()) ? root.getAsJsonObject("data") : null;
            }
            case CUSTOM_PACKET: {
                int headerSize = 1 + Integer.BYTES;
                if (message.length <= headerSize || ByteBuffer.wrap(message, 1, Integer.BYTES).getInt() != PLAYER_FASHION_PACKET) {
                    return null;
                }
                byte[] json = Arrays.copyOfRange(message, headerSize, message.length);
                if (json[0] != '{') {
                    try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(json))) {
                        json = in.readNBytes(MAX_MESSAGE_SIZE);
                    }
                }
                return JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject()
                        .getAsJsonObject("players");
            }
            default:
                return null;
        }
    }

    private static void removeEldest(LinkedHashMap<?, ?> map) {
        Iterator<?> eldest = map.keySet().iterator();
        eldest.next();
        eldest.remove();
    }

    List<Packet<?>> snapshot() {
        List<Packet<?>> packets = new ArrayList<>();
        for (Message message : new LinkedHashSet<>(players.values())) {
            packets.addAll(message.packets);
        }
        return packets;
    }
}
