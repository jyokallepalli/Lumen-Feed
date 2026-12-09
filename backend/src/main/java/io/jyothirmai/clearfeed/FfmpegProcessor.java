package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Runs the ffmpeg program. Arguments are passed as a list, so no shell ever parses them. */
public class FfmpegProcessor implements VideoProcessor {
    private final String ffmpeg;
    private final Duration timeout;

    public FfmpegProcessor(String ffmpeg, Duration timeout) {
        this.ffmpeg = ffmpeg;
        this.timeout = timeout;
    }

    @Override
    public void process(Path original, Path thumbnail, Path small) throws IOException {
        makeThumbnail(original, thumbnail);
        makeSmallVersion(original, small);
    }

    private void makeThumbnail(Path original, Path thumbnail) throws IOException {
        Path temp = thumbnail.resolveSibling(thumbnail.getFileName() + ".part.jpg");
        try {
            // Frame at 1 second; clips shorter than that fall back to the first frame.
            try {
                run(args(original, temp, "-ss", "1", "-frames:v", "1", "-vf", "scale=-2:'min(480,ih)'"));
            } catch (ExitCodeException tooShort) {
                // Some ffmpeg versions exit with an error when 1 second is past the end of the clip.
            }
            if (!Files.exists(temp) || Files.size(temp) == 0) {
                run(args(original, temp, "-frames:v", "1", "-vf", "scale=-2:'min(480,ih)'"));
            }
            if (!Files.exists(temp) || Files.size(temp) == 0) {
                throw new IOException("ffmpeg produced no thumbnail");
            }
            Files.move(temp, thumbnail, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void makeSmallVersion(Path original, Path small) throws IOException {
        Path temp = small.resolveSibling(small.getFileName() + ".part.mp4");
        try {
            run(args(original, temp,
                    "-map", "0:v:0", "-map", "0:a:0?",
                    "-vf", "scale=-2:'min(480,ih)'",
                    "-c:v", "libx264", "-preset", "veryfast", "-crf", "28", "-pix_fmt", "yuv420p",
                    "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart"));
            if (!Files.exists(temp) || Files.size(temp) == 0) {
                throw new IOException("ffmpeg produced no video");
            }
            Files.move(temp, small, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private List<String> args(Path in, Path out, String... extra) {
        List<String> a = new ArrayList<>(List.of(ffmpeg, "-nostdin", "-loglevel", "error", "-y"));
        // Options placed before -i (such as -ss) apply to the input.
        int i = 0;
        while (i < extra.length && extra[i].equals("-ss")) {
            a.add(extra[i++]);
            a.add(extra[i++]);
        }
        a.add("-i");
        a.add(in.toString());
        while (i < extra.length) {
            a.add(extra[i++]);
        }
        a.add("-f");
        a.add(out.getFileName().toString().endsWith(".jpg") ? "image2" : "mp4");
        a.add(out.toString());
        return a;
    }

    /** ffmpeg ran but reported an error, as opposed to not starting or timing out. */
    private static class ExitCodeException extends IOException {
        ExitCodeException(String message) {
            super(message);
        }
    }

    private void run(List<String> command) throws IOException {
        Path log = Files.createTempFile("ffmpeg", ".log");
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start();
            try {
                if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                    throw new IOException("ffmpeg timed out after " + timeout.toSeconds() + "s");
                }
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while running ffmpeg", e);
            }
            if (process.exitValue() != 0) {
                String output = Files.readString(log).strip();
                String tail = output.length() > 500 ? output.substring(output.length() - 500) : output;
                throw new ExitCodeException("ffmpeg exited with code " + process.exitValue() + ": " + tail);
            }
        } finally {
            Files.deleteIfExists(log);
        }
    }
}
