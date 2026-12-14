package com.replaymod.compat.tacz;

import com.replaymod.render.hooks.EntityRendererHandler;
import com.replaymod.replay.ReplayModReplay;
import net.minecraft.client.MinecraftClient;

/**
 * The system clock, except that while a video is rendered it advances by the length of each frame of the video
 * instead of by how long the frame took to render.
 *
 * <p>TACZ times what it animates, from a gun being drawn to its muzzle flash, by the system clock. A video is hardly
 * ever rendered at the speed it plays at, so going by the system clock these take more or less of the video than they
 * should, by however much rendering is faster or slower.</p>
 *
 * <p>TACZ keeps the times it has read and compares them with later ones, so the clock never jumps while there is a
 * replay: it carries on from where a video has left it. Outside of replays it is the system clock, always.</p>
 */
public final class VideoClock {
    /** What {@link System#currentTimeMillis} read at the origin of {@link System#nanoTime}. */
    private static final long NANO_TIME_ORIGIN_MILLIS = System.currentTimeMillis() - System.nanoTime() / 1_000_000;

    /** By how much the clock is ahead of the system's, from the videos rendered in the replay which is open. */
    private static volatile long aheadNanos;
    /** The video whose frame times {@link #frameToClockNanos} is for. */
    private static volatile EntityRendererHandler video;
    private static volatile long frameToClockNanos;

    private VideoClock() {
    }

    public static long nanoTime() {
        long system = System.nanoTime();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.gameRenderer == null) {
            return system; // asked while the game is still starting
        }
        EntityRendererHandler rendering = ((EntityRendererHandler.IEntityRenderer) mc.gameRenderer).replayModRender_getHandler();
        long frame = rendering == null ? 0 : rendering.getFakeFinishTimeNano();
        if (frame == 0) {
            // No video, or one which has yet to get to its first frame
            if (rendering == null) {
                video = null;
            }
            if (aheadNanos != 0 && ReplayModReplay.instance.getReplayHandler() == null) {
                aheadNanos = 0;
            }
            return system + aheadNanos;
        }
        if (video != rendering) {
            video = rendering;
            frameToClockNanos = system + aheadNanos - frame;
        }
        long clock = frame + frameToClockNanos;
        aheadNanos = clock - system;
        return clock;
    }

    public static long currentTimeMillis() {
        long clock = nanoTime();
        return aheadNanos == 0 ? System.currentTimeMillis() : NANO_TIME_ORIGIN_MILLIS + clock / 1_000_000;
    }
}
