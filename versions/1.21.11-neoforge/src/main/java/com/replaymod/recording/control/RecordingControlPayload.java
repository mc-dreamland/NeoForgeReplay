package com.replaymod.recording.control;

import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.regex.Pattern;

/**
 * Server-to-client plugin message on {@value #CHANNEL_NAME} which starts or stops recording.
 * <p>
 * The payload is the action byte, optionally followed by the file name the recording is saved under:
 * <pre>
 * byte   action    1 starts a recording, 0 stops the current one
 * string fileName  optional; VarInt byte length followed by that many bytes of UTF-8 (a Minecraft protocol string)
 * </pre>
 * {@value #ACTION_START} only starts a recording if the player enabled
 * {@link com.replaymod.recording.Setting#AUTO_RECORD_MATCHES}. A message of only the action byte is what servers sent
 * before file names were added and keeps the default name; clients from before ignore everything after the action.
 *
 * @param replayName name requested by the server for the replay file, without extension and reduced to what is safe
 *                   as a file name (see {@link #toReplayName}), or {@code null} if it sent none
 */
public record RecordingControlPayload(int action, String replayName) implements CustomPayload {
    public static final String CHANNEL_NAME = "replaymod:recording";
    public static final int ACTION_STOP = 0;
    public static final int ACTION_START = 1;
    /** Decoded from an empty message; ignored. */
    public static final int ACTION_NONE = -1;
    /**
     * Longest accepted file name in characters. Leaves room for the extension and a duplicate counter within the 255
     * a file name may have.
     */
    public static final int MAX_FILE_NAME_LENGTH = 100;

    private static final Logger LOGGER = LogManager.getLogger("ReplayMod/RecordingControl");
    private static final String EXTENSION = ".mcpr";
    /** Path separators, characters Windows rejects in file names, and control characters. */
    private static final Pattern UNSAFE_FILE_NAME_CHARS = Pattern.compile("[\\x00-\\x1f\\x7f\\\\/:*?\"<>|]");
    /** Windows drops these from the end of a file name, and a name of only dots is a directory. */
    private static final Pattern TRAILING_DOTS_AND_SPACES = Pattern.compile("[. ]+$");

    public static final Id<RecordingControlPayload> ID = new Id<>(Identifier.of(CHANNEL_NAME));
    // Plugin messages are sent by arbitrary server software, and a failure to decode one disconnects the client, so
    // nothing here may throw: a malformed file name is dropped and any trailing bytes are consumed.
    public static final PacketCodec<? super PacketByteBuf, RecordingControlPayload> CODEC = PacketCodec.ofStatic(
            (buf, payload) -> {
                buf.writeByte(payload.action());
                if (payload.replayName() != null) {
                    buf.writeString(payload.replayName());
                }
            },
            buf -> {
                int action = buf.isReadable() ? buf.readUnsignedByte() : ACTION_NONE;
                String replayName = null;
                if (buf.isReadable()) {
                    try {
                        replayName = toReplayName(buf.readString(MAX_FILE_NAME_LENGTH));
                    } catch (RuntimeException e) {
                        LOGGER.warn("Ignoring malformed file name in recording control message", e);
                    }
                }
                buf.skipBytes(buf.readableBytes());
                return new RecordingControlPayload(action, replayName);
            }
    );

    /**
     * Turns a file name sent by the server into a replay name which cannot leave the replay folder: the extension is
     * dropped and every character with a meaning to the file system is replaced. Returns {@code null} if nothing
     * usable is left.
     */
    static String toReplayName(String fileName) {
        String name = fileName;
        if (name.regionMatches(true, name.length() - EXTENSION.length(), EXTENSION, 0, EXTENSION.length())) {
            name = name.substring(0, name.length() - EXTENSION.length());
        }
        name = UNSAFE_FILE_NAME_CHARS.matcher(name).replaceAll("_").strip();
        name = TRAILING_DOTS_AND_SPACES.matcher(name).replaceFirst("");
        return name.isEmpty() ? null : name;
    }

    @Override
    public Id<RecordingControlPayload> getId() {
        return ID;
    }
}
