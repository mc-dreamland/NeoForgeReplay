package com.replaymod.recording.instant;

import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.PacketType;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.zip.DeflaterOutputStream;

import static org.junit.Assert.assertEquals;

public class HeyPixelFashionCaptureTest {
    private static final String A = "0284e820-30ea-4eaf-afeb-fc1bdff275da";
    private static final String B = "e832dc20-b294-4424-8b15-e033655d920c";

    private final HeyPixelFashionCapture capture = new HeyPixelFashionCapture();

    @Test
    public void keepsTheLatestMessageOfEachPlayerInEitherFormat() throws IOException {
        send("a1", event(A));
        Message b = send("b", customPacket(119, B));
        Message a2 = send("a2", customPacket(119, A));
        assertEquals(List.of(b, a2), capture.snapshot());

        Message a3 = send("a3", event(A));
        assertEquals(List.of(b, a3), capture.snapshot());
    }

    @Test
    public void keepsAMessageForAsLongAsItIsTheLatestOfAnyPlayer() throws IOException {
        Message everyone = send("everyone", customPacket(119, A, B));
        Message a = send("a", customPacket(119, A));
        assertEquals(List.of(everyone, a), capture.snapshot());

        Message b = send("b", customPacket(119, B));
        assertEquals(List.of(a, b), capture.snapshot());
    }

    @Test
    public void keepsAllPartsOfAFragmentedMessage() throws IOException {
        byte[] message = customPacket(119, A, B);
        int length = message.length / 3 + 1;
        Message first = send("first", fragment(message, 5, 0, length));
        Message last = send("last", fragment(message, 5, 2, length));
        assertEquals(List.of(), capture.snapshot());
        send("last again", fragment(message, 5, 2, length));
        Message second = send("second", fragment(message, 5, 1, length));
        assertEquals(List.of(first, second, last), capture.snapshot());

        Message a = send("a", event(A));
        assertEquals(List.of(first, second, last, a), capture.snapshot());
    }

    @Test
    public void ignoresOtherAndMalformedMessages() throws IOException {
        Message a = send("a", event(A));
        send("horn", json("{\"plugin\":\"Horn\",\"event\":\"HornEvent\",\"data\":{\"message\":\"sendPlayersFashionEquipInfoToPlayer\"}}"));
        send("battle pass", customPacket(122, A));
        send("empty", new byte[0]);
        send("garbage", new byte[]{(byte) 250, 0, 0, 0, 119, 1, 2, 3});
        send("no json", json("{sendPlayersFashionEquipInfoToPlayer"));
        send("npc", json("{\"event\":\"sendPlayersFashionEquipInfoToPlayer\",\"data\":{\"12\":{\"wing\":{}}}}"));
        send("bad fragment", ByteBuffer.allocate(28).putInt(Integer.MAX_VALUE).array());
        assertEquals(List.of(a), capture.snapshot());
    }

    private Message send(String name, byte[] content) {
        Message message = new Message(name);
        capture.accept(message, content);
        return message;
    }

    private static String players(String... uuids) {
        StringBuilder players = new StringBuilder();
        for (String uuid : uuids) {
            players.append(players.length() == 0 ? "" : ",").append('"').append(uuid).append("\":{\"uuid\":\"").append(uuid)
                    .append("\",\"name\":\"温岸_1\",\"fashion\":{\"WING\":\"dragonwings_grap\"}}");
        }
        return "{" + players + "}";
    }

    private static byte[] event(String... uuids) {
        return json("{\"plugin\":\"Fashion\",\"data\":" + players(uuids) + ",\"event\":\"sendPlayersFashionEquipInfoToPlayer\"}");
    }

    private static byte[] json(String json) {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(1 + bytes.length).put((byte) 233).put(bytes).array();
    }

    private static byte[] customPacket(int id, String... uuids) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(ByteBuffer.allocate(5).put((byte) 250).putInt(id).array());
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(out)) {
            deflater.write(("{\"type\":\"players\",\"players\":" + players(uuids) + "}").getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    private static byte[] fragment(byte[] message, int id, int index, int length) {
        byte[] part = Arrays.copyOfRange(message, index * length, Math.min(message.length, (index + 1) * length));
        return ByteBuffer.allocate(28 + part.length).putInt(Integer.MAX_VALUE).putInt(1).putInt(id)
                .putInt(message.length).putInt(index).putInt(3).putInt(part.length).put(part).array();
    }

    /** Stands in for the packet a message arrived in, of which the capture only keeps hold. */
    private record Message(String name) implements Packet<ClientPlayPacketListener> {
        @Override
        public PacketType<? extends Packet<ClientPlayPacketListener>> getPacketType() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void apply(ClientPlayPacketListener listener) {
            throw new UnsupportedOperationException();
        }
    }
}
