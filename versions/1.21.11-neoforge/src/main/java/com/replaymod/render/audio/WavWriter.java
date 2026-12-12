package com.replaymod.render.audio;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Streams 16-bit PCM into a WAV file whose length is only known once it is closed. */
final class WavWriter implements Closeable {
    private static final int HEADER_SIZE = 44;
    private static final long MAX_DATA_SIZE = 0xFFFFFFFFL - (HEADER_SIZE - 8);

    private final FileChannel channel;
    private final int sampleRate;
    private final int channels;
    private long dataSize;

    WavWriter(Path file, int sampleRate, int channels) throws IOException {
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.channel = FileChannel.open(file,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
        writeFully(header());
    }

    /** @param pcm interleaved little-endian 16-bit samples */
    void write(ByteBuffer pcm) throws IOException {
        dataSize += pcm.remaining();
        writeFully(pcm);
    }

    @Override
    public void close() throws IOException {
        try {
            channel.position(0);
            writeFully(header());
        } finally {
            channel.close();
        }
    }

    private void writeFully(ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
    }

    private ByteBuffer header() {
        int bytesPerFrame = channels * 2;
        // The size fields are 32 bit, players read to the end of the file when the data outgrows them
        int size = (int) Math.min(dataSize, MAX_DATA_SIZE);
        ByteBuffer header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(size + HEADER_SIZE - 8);
        header.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        header.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        header.putShort((short) 1); // PCM
        header.putShort((short) channels);
        header.putInt(sampleRate);
        header.putInt(sampleRate * bytesPerFrame);
        header.putShort((short) bytesPerFrame);
        header.putShort((short) 16);
        header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(size);
        return header.flip();
    }
}
