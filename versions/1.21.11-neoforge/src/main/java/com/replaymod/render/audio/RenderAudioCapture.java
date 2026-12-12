package com.replaymod.render.audio;

import com.replaymod.core.versions.MCVer;
import com.replaymod.render.RenderSettings;
import com.replaymod.render.audio.mixin.SoundEngineAccessor;
import com.replaymod.render.audio.mixin.SoundManagerAccessor;
import com.replaymod.render.audio.mixin.SoundSystemAccessor;
import com.replaymod.replay.camera.CameraEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.sound.SoundListenerTransform;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.openal.SOFTLoopback;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;

import static com.replaymod.render.ReplayModRender.LOGGER;

/**
 * Records the sound of a video being rendered into a WAV file next to it, for {@link AudioMuxer} to add to the video.
 * <p>
 * For the duration of the render the sound engine runs on a {@link LoopbackAudioDevice}. After each frame it is asked
 * for exactly the samples that frame lasts, heard from where the camera was in that frame.
 */
public final class RenderAudioCapture implements Closeable {
    private static final int BYTES_PER_FRAME = LoopbackAudioDevice.CHANNELS * LoopbackAudioDevice.BYTES_PER_SAMPLE;

    private final MinecraftClient mc = MCVer.getMinecraft();
    private final WavWriter writer;
    private final int fps;
    private final boolean stabilizeRoll;

    private long videoFrames;
    private long samplesWritten;
    private ByteBuffer buffer = BufferUtils.createByteBuffer(0);

    private RenderAudioCapture(WavWriter writer, int fps, boolean stabilizeRoll) {
        this.writer = writer;
        this.fps = fps;
        this.stabilizeRoll = stabilizeRoll;
    }

    /** The audio of {@code video.mp4} goes to {@code video.wav}. */
    public static File audioFile(File videoFile) {
        String name = videoFile.getName();
        int extension = name.lastIndexOf('.');
        return new File(videoFile.getParentFile(), (extension > 0 ? name.substring(0, extension) : name) + ".wav");
    }

    /**
     * Moves the sound engine onto a loopback device, which silences the speakers until {@link #close()}.
     *
     * @return {@code null} if the sound engine cannot run on a loopback device, in which case it is left as it was
     */
    public static RenderAudioCapture start(RenderSettings settings) throws IOException {
        MinecraftClient mc = MCVer.getMinecraft();
        File file = audioFile(settings.getOutputFile());
        WavWriter writer = new WavWriter(file.toPath(), LoopbackAudioDevice.SAMPLE_RATE, LoopbackAudioDevice.CHANNELS);

        LoopbackAudioDevice.setRequested(true);
        mc.getSoundManager().reloadSounds();
        if (!LoopbackAudioDevice.isOpen() || !soundSystem(mc).isStarted()) {
            LOGGER.error("Sound engine did not start on a loopback device, rendering without audio");
            LoopbackAudioDevice.setRequested(false);
            mc.getSoundManager().reloadSounds();
            writer.close();
            Files.delete(file.toPath());
            return null;
        }

        LOGGER.info("Exporting audio to {}", file);
        return new RenderAudioCapture(writer, settings.getFramesPerSecond(), settings.isStabilizeRoll());
    }

    /** Appends the sound of the video frame which has just been rendered. */
    public void renderFrame() throws IOException {
        videoFrames++;
        // Derived from the frame count so that rounding never accumulates, whatever the frame rate
        long samplesDue = videoFrames * LoopbackAudioDevice.SAMPLE_RATE / fps;
        writer.write(render((int) (samplesDue - samplesWritten)));
        samplesWritten = samplesDue;
    }

    /** Lets the given time pass unheard, for game time which elapses before the first frame of the video. */
    public void skip(int millis) {
        render(LoopbackAudioDevice.SAMPLE_RATE * millis / 1000);
    }

    private ByteBuffer render(int samples) {
        SoundSystemAccessor soundSystem = soundSystem(mc);
        if (!LoopbackAudioDevice.isOpen() || !soundSystem.isStarted()) {
            throw new IllegalStateException("Sound engine left the loopback device while audio was being exported");
        }

        updateListener(soundSystem);
        LoopbackAudioDevice.awaitStartingSounds();
        // Streamed sounds are refilled once per game tick, which a slow motion section of the video stretches out
        // far beyond the couple of seconds they have buffered
        soundSystem.getChannel().tick();

        int bytes = samples * BYTES_PER_FRAME;
        if (buffer.capacity() < bytes) {
            buffer = BufferUtils.createByteBuffer(bytes);
        }
        ByteBuffer pcm = buffer.clear().limit(bytes);
        long device = ((SoundEngineAccessor) soundSystem.getSoundEngine()).getDevicePointer();
        // Queued behind everything the game has asked of the sound engine up to this frame
        soundSystem.getTaskQueue().submitAndJoin(() -> SOFTLoopback.alcRenderSamplesSOFT(device, pcm, samples));
        return pcm;
    }

    /** Vanilla does this once per frame it presents, none of which happen during a render. */
    private void updateListener(SoundSystemAccessor soundSystem) {
        Camera camera = mc.gameRenderer.getCamera();
        if (!camera.isReady()) {
            return;
        }
        Vector3f forward = new Vector3f(camera.getHorizontalPlane());
        Vector3f up = new Vector3f(camera.getVerticalPlane());
        Entity entity = mc.getCameraEntity();
        if (entity instanceof CameraEntity && !stabilizeRoll) {
            // Roll is applied to the view matrix only, the vanilla camera never learns of it
            up.rotateAxis((float) Math.toRadians(((CameraEntity) entity).roll), forward.x, forward.y, forward.z);
        }
        SoundListenerTransform transform =
                new SoundListenerTransform(camera.getCameraPos(), new Vec3d(forward), new Vec3d(up));
        soundSystem.getTaskQueue().execute(() -> soundSystem.getListener().setTransform(transform));
    }

    /** Finishes the file and returns the sound engine to the user's output device. */
    @Override
    public void close() throws IOException {
        try {
            writer.close();
        } finally {
            LoopbackAudioDevice.setRequested(false);
            LoopbackAudioDevice.forgetStartingSounds();
            mc.getSoundManager().reloadSounds();
        }
    }

    private static SoundSystemAccessor soundSystem(MinecraftClient mc) {
        return (SoundSystemAccessor) ((SoundManagerAccessor) mc.getSoundManager()).getSoundSystem();
    }
}
