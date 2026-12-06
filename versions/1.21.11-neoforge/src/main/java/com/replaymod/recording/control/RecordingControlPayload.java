package com.replaymod.recording.control;

import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * Server-to-client plugin message on {@value #CHANNEL_NAME} which starts or stops recording.
 * <p>
 * The payload is a single byte: {@value #ACTION_START} starts a recording (only if the player enabled
 * {@link com.replaymod.recording.Setting#AUTO_RECORD_MATCHES}), {@value #ACTION_STOP} stops the current one.
 */
public record RecordingControlPayload(int action) implements CustomPayload {
    public static final String CHANNEL_NAME = "replaymod:recording";
    public static final int ACTION_STOP = 0;
    public static final int ACTION_START = 1;
    /** Decoded from an empty message; ignored. */
    public static final int ACTION_NONE = -1;

    public static final Id<RecordingControlPayload> ID = new Id<>(Identifier.of(CHANNEL_NAME));
    // Plugin messages are sent by arbitrary server software, so any trailing bytes are consumed (left-over bytes would
    // fail decoding and disconnect the client) and only the first one is interpreted.
    public static final PacketCodec<? super PacketByteBuf, RecordingControlPayload> CODEC = PacketCodec.ofStatic(
            (buf, payload) -> buf.writeByte(payload.action()),
            buf -> {
                int action = buf.isReadable() ? buf.readUnsignedByte() : ACTION_NONE;
                buf.skipBytes(buf.readableBytes());
                return new RecordingControlPayload(action);
            }
    );

    @Override
    public Id<RecordingControlPayload> getId() {
        return ID;
    }
}
