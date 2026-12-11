package com.replaymod.recording.control;

import io.netty.buffer.Unpooled;
import net.minecraft.network.PacketByteBuf;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class RecordingControlPayloadTest {
    @Test
    public void messagesWithoutFileNameKeepTheDefaultName() {
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_START, null), decode(message(1)));
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_STOP, null), decode(message(0)));
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_NONE, null), decode(message()));
        // An empty name is no name
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_START, null), decode(message(1, 0)));
    }

    @Test
    public void readsFileNameForStartAndStop() {
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_START, "bedwars-42"),
                decode(message(1).writeString("bedwars-42")));
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_STOP, "起床战争 第3局"),
                decode(message(0).writeString("起床战争 第3局.mcpr")));
    }

    @Test
    public void hasTheDocumentedWireFormat() {
        byte[] name = "对局".getBytes(StandardCharsets.UTF_8);
        PacketByteBuf buf = message(1, name.length);
        buf.writeBytes(name);
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_START, "对局"), decode(buf));
    }

    @Test
    public void malformedFileNameStillYieldsTheAction() {
        // Announces more bytes than the message has
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_STOP, null),
                decode(message(0, 5, 'a')));
        // Unterminated VarInt
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_START, null),
                decode(message(1, 0x80)));
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_START, null),
                decode(message(1).writeString("x".repeat(RecordingControlPayload.MAX_FILE_NAME_LENGTH + 1), 1000)));
    }

    @Test
    public void consumesBytesAfterTheFileName() {
        PacketByteBuf buf = message(1).writeString("match");
        buf.writeLong(42);
        assertEquals(new RecordingControlPayload(RecordingControlPayload.ACTION_START, "match"), decode(buf));
    }

    @Test
    public void fileNameCannotLeaveTheReplayFolder() {
        assertEquals(".._.._evil", RecordingControlPayload.toReplayName("../../evil"));
        assertEquals("C__Windows_evil", RecordingControlPayload.toReplayName("C:\\Windows\\evil.MCPR"));
        assertEquals("a_b", RecordingControlPayload.toReplayName("a\u0000b"));
        assertEquals("name", RecordingControlPayload.toReplayName("  name. . "));
        assertNull(RecordingControlPayload.toReplayName(".."));
        assertNull(RecordingControlPayload.toReplayName(".mcpr"));
        assertNull(RecordingControlPayload.toReplayName("   "));
    }

    @Test
    public void encodedPayloadDecodesToItself() {
        for (RecordingControlPayload payload : new RecordingControlPayload[]{
                new RecordingControlPayload(RecordingControlPayload.ACTION_START, "match 7"),
                new RecordingControlPayload(RecordingControlPayload.ACTION_STOP, null),
        }) {
            PacketByteBuf buf = message();
            RecordingControlPayload.CODEC.encode(buf, payload);
            assertEquals(payload, decode(buf));
        }
    }

    private static PacketByteBuf message(int... bytes) {
        PacketByteBuf buf = new PacketByteBuf(Unpooled.buffer());
        for (int value : bytes) {
            buf.writeByte(value);
        }
        return buf;
    }

    /** Decodes the message and checks it was consumed entirely, which the game requires of every payload. */
    private static RecordingControlPayload decode(PacketByteBuf buf) {
        RecordingControlPayload payload = RecordingControlPayload.CODEC.decode(buf);
        assertEquals(0, buf.readableBytes());
        return payload;
    }
}
