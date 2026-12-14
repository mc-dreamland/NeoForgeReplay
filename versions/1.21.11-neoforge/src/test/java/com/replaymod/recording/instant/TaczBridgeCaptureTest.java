package com.replaymod.recording.instant;

import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.PacketType;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TaczBridgeCaptureTest {
    private final TaczBridgeCapture capture = new TaczBridgeCapture();

    @Test
    public void keepsTheHandshakeInOrder() {
        Message welcome = send("welcome", "{\"nonce\":\"n\",\"hash\":\"h\"}");
        Message first = send("pack", "{\"hash\":\"h\",\"index\":0,\"count\":2,\"bytes\":\"AA==\"}");
        Message second = send("pack", "{\"hash\":\"h\",\"index\":1,\"count\":2,\"bytes\":\"AA==\"}");
        Message ready = send("ready", "{\"nonce\":\"n\"}");
        send("event", "{\"entity\":1}");
        send("ballistics", "{\"shots\":[]}");

        assertEquals(Arrays.asList(welcome, first, second, ready), capture.snapshot().handshake());
    }

    @Test
    public void keepsTheLatestStateOfEachEntity() {
        handshake();
        send("state", "{\"entity\":7,\"seq\":1}");
        Message other = send("state", "{\"entity\":9,\"seq\":1}");
        Message latest = send("state", "{\"entity\":7,\"seq\":2}");

        assertEquals(new ArrayList<>(Arrays.asList(other, latest)),
                new ArrayList<>(capture.snapshot().states().values()));
        assertEquals(latest, capture.snapshot().states().get(7));
    }

    @Test
    public void aNewGreetingStartsOver() {
        handshake();
        send("state", "{\"entity\":7}");
        Message welcome = send("welcome", "{\"nonce\":\"m\",\"hash\":\"i\"}");

        assertEquals(List.of(welcome), capture.snapshot().handshake());
        assertTrue(capture.snapshot().states().isEmpty());
    }

    @Test
    public void nothingIsKeptOfWhatTaczIgnoresOrGivesUpOn() {
        // Without a greeting
        send("pack", "{\"hash\":\"h\",\"index\":0,\"count\":1,\"bytes\":\"AA==\"}");
        send("ready", "{\"nonce\":\"n\"}");
        send("state", "{\"entity\":7}");
        assertTrue(capture.snapshot().handshake().isEmpty());
        assertTrue(capture.snapshot().states().isEmpty());

        // Before the go-ahead
        send("welcome", "{\"nonce\":\"n\",\"hash\":\"h\"}");
        send("state", "{\"entity\":7}");
        assertTrue(capture.snapshot().states().isEmpty());

        handshake();
        send("goodbye", "{}");
        assertTrue(capture.snapshot().handshake().isEmpty());

        handshake();
        capture.accept(new Message("garbage"), "not json".getBytes(StandardCharsets.UTF_8));
        assertTrue(capture.snapshot().handshake().isEmpty());

        handshake();
        send("state", "{\"entity\":\"none\"}");
        assertTrue(capture.snapshot().handshake().isEmpty());
    }

    @Test
    public void findsTheTypeWhereverItIsInTheMessage() {
        Message welcome = new Message("welcome");
        capture.accept(welcome, "{\"data\":{\"type\":\"goodbye\",\"nested\":[{\"type\":\"x\"}]},\"type\":\"welcome\",\"version\":5}"
                .getBytes(StandardCharsets.UTF_8));

        assertEquals(List.of(welcome), capture.snapshot().handshake());
    }

    @Test
    public void aSnapshotIsUnaffectedByWhatFollows() {
        handshake();
        send("state", "{\"entity\":7}");
        TaczBridgeCapture.Snapshot snapshot = capture.snapshot();
        send("state", "{\"entity\":8}");
        send("goodbye", "{}");

        assertEquals(3, snapshot.handshake().size());
        assertEquals(1, snapshot.states().size());
    }

    private void handshake() {
        send("welcome", "{\"nonce\":\"n\",\"hash\":\"h\"}");
        send("pack", "{\"hash\":\"h\",\"index\":0,\"count\":1,\"bytes\":\"AA==\"}");
        send("ready", "{\"nonce\":\"n\"}");
    }

    private Message send(String type, String data) {
        Message message = new Message(type);
        capture.accept(message, ("{\"version\":5,\"type\":\"" + type + "\",\"data\":" + data + "}")
                .getBytes(StandardCharsets.UTF_8));
        return message;
    }

    /** Stands in for the packet a message arrived in, of which the capture only keeps hold. */
    private record Message(String type) implements Packet<ClientPlayPacketListener> {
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
