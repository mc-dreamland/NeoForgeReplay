package com.replaymod.render.audio;

import com.replaymod.render.RenderSettings;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static com.replaymod.render.ReplayModRender.LOGGER;

/** Puts the exported audio into the rendered video as an audio track of its own, leaving the video track untouched. */
public final class AudioMuxer {
    private AudioMuxer() {
    }

    /**
     * @return whether the audio is now part of the video, in which case the audio file is gone. Otherwise both files
     *         are as they were.
     */
    public static boolean mux(RenderSettings settings, File video, File audio) {
        String name = video.getName();
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        List<String> codec;
        switch (extension) {
            case "mp4":
            case "mov":
            case "mkv":
                codec = Arrays.asList("-c:a", "aac", "-b:a", "256k");
                break;
            case "webm":
                codec = Arrays.asList("-c:a", "libopus", "-b:a", "192k");
                break;
            default:
                // Image sequences and the like have no place for an audio track
                return false;
        }
        if (!video.isFile() || !audio.isFile()) {
            return false;
        }

        File muxed = new File(video.getParentFile(), name.substring(0, dot) + ".muxing." + extension);
        List<String> command = new ArrayList<>(Arrays.asList(
                settings.getExportCommandOrDefault(), "-y", "-hide_banner",
                "-i", video.getName(), "-i", audio.getName(),
                "-map", "0:v", "-map", "1:a", "-c:v", "copy"));
        command.addAll(codec);
        command.add(muxed.getName());

        LOGGER.info("Adding audio track to {}", video);
        try {
            Process process = new ProcessBuilder(command)
                    .directory(video.getParentFile())
                    .redirectErrorStream(true)
                    .start();
            process.getOutputStream().close();
            String log = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                LOGGER.error("ffmpeg exited with {} while adding the audio track, keeping {}:\n{}", exitCode, audio, log);
                Files.deleteIfExists(muxed.toPath());
                return false;
            }
            Files.move(muxed.toPath(), video.toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.delete(audio.toPath());
            return true;
        } catch (IOException e) {
            LOGGER.error("Failed to add the audio track, keeping {}:", audio, e);
            muxed.delete();
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            muxed.delete();
            return false;
        }
    }
}
