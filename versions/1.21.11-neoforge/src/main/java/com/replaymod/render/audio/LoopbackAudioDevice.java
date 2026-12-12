package com.replaymod.render.audio;

import org.lwjgl.BufferUtils;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.SOFTLoopback;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Switches Minecraft's sound engine between the user's speakers and an OpenAL loopback device.
 * <p>
 * A loopback device has no clock and no output of its own: it mixes exactly as many samples as it is asked for and
 * hands them back. Running the unmodified sound engine on one therefore yields the very mix the game would have
 * played, with its attenuation, panning and pitch, yet advancing in step with the rendered frames rather than with
 * real time.
 */
public final class LoopbackAudioDevice {
    public static final int SAMPLE_RATE = 48000;
    public static final int CHANNELS = 2;
    public static final int BYTES_PER_SAMPLE = 2;

    private static volatile boolean requested;
    private static volatile boolean open;
    private static final Queue<CompletableFuture<?>> startingSounds = new ConcurrentLinkedQueue<>();

    private LoopbackAudioDevice() {
    }

    /** Selects the kind of device the sound engine opens the next time it starts. */
    static void setRequested(boolean requested) {
        LoopbackAudioDevice.requested = requested;
    }

    /** Whether the sound engine is currently running on a loopback device. */
    public static boolean isOpen() {
        return open;
    }

    /**
     * Called by the sound engine in place of opening an output device.
     *
     * @return the loopback device, or 0 if the engine should open the regular output device
     */
    public static long openIfRequested() {
        open = false;
        if (!requested) {
            return 0;
        }
        long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((ByteBuffer) null);
        if (device == 0) {
            throw new IllegalStateException("Failed to open OpenAL loopback device");
        }
        if (!SOFTLoopback.alcIsRenderFormatSupportedSOFT(
                device, SAMPLE_RATE, SOFTLoopback.ALC_STEREO_SOFT, SOFTLoopback.ALC_SHORT_SOFT)) {
            ALC10.alcCloseDevice(device);
            throw new IllegalStateException("OpenAL loopback device cannot render 16-bit stereo at " + SAMPLE_RATE + " Hz");
        }
        open = true;
        return device;
    }

    /**
     * Adds the render format, which a loopback device has to be told, to the context attributes of the sound engine.
     *
     * @param attributes zero-terminated attribute list for the regular output device
     */
    public static IntBuffer contextAttributes(IntBuffer attributes) {
        if (!open) {
            return attributes;
        }
        int inherited = attributes.remaining() - 1;
        IntBuffer result = BufferUtils.createIntBuffer(inherited + 7);
        for (int i = 0; i < inherited; i++) {
            result.put(attributes.get(attributes.position() + i));
        }
        return result
                .put(SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT).put(SOFTLoopback.ALC_STEREO_SOFT)
                .put(SOFTLoopback.ALC_FORMAT_TYPE_SOFT).put(SOFTLoopback.ALC_SHORT_SOFT)
                .put(ALC10.ALC_FREQUENCY).put(SAMPLE_RATE)
                .put(0)
                .flip();
    }

    /**
     * Sounds are decoded on worker threads and only start once that is done, however long it takes in real time.
     *
     * @param started completes once the sound has been handed to the sound engine thread
     */
    public static void soundStarting(CompletableFuture<?> started) {
        if (open) {
            startingSounds.add(started);
        }
    }

    /** Blocks until every sound requested so far has been handed to the sound engine thread. */
    static void awaitStartingSounds() {
        CompletableFuture<?> started;
        while ((started = startingSounds.poll()) != null) {
            // A sound which fails to load is reported by the sound engine, and is silent in game as well
            started.exceptionally(error -> null).join();
        }
    }

    static void forgetStartingSounds() {
        startingSounds.clear();
    }
}
