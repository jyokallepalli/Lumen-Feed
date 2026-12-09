package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** Runs the real ffmpeg. Skipped on machines that do not have it installed. */
class FfmpegProcessorTest {
    private static boolean run(String... command) {
        try {
            return new ProcessBuilder(command).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static Path sample(Path dir, double seconds) throws IOException {
        Path file = dir.resolve("sample.video");
        boolean ok = run("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i",
                "testsrc=size=640x1136:rate=24:duration=" + seconds,
                "-f", "lavfi", "-i", "sine=duration=" + seconds,
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "-f", "mp4", file.toString());
        Assumptions.assumeTrue(ok, "ffmpeg with libx264 is not installed");
        return file;
    }

    @Test
    void createsThumbnailAndSmallerVideo() throws Exception {
        Path dir = Files.createTempDirectory("ffmpeg");
        Path original = sample(dir, 3);
        Path thumb = dir.resolve("t.thumb.jpg");
        Path small = dir.resolve("t.small.mp4");
        new FfmpegProcessor("ffmpeg", Duration.ofSeconds(60)).process(original, thumb, small);
        assertTrue(Files.size(thumb) > 0);
        assertTrue(Files.size(small) > 0);
        assertEquals(0xFF, Files.readAllBytes(thumb)[0] & 0xFF); // JPEG starts FF D8
        try (var files = Files.list(dir)) {
            assertEquals(0L, files.filter(p -> p.toString().contains(".part")).count());
        }
    }

    @Test
    void clipShorterThanOneSecondStillGetsAThumbnail() throws Exception {
        Path dir = Files.createTempDirectory("ffmpeg");
        Path original = sample(dir, 0.5);
        Path thumb = dir.resolve("t.thumb.jpg");
        new FfmpegProcessor("ffmpeg", Duration.ofSeconds(60)).process(original, thumb, dir.resolve("t.small.mp4"));
        assertTrue(Files.size(thumb) > 0);
    }

    @Test
    void corruptFileFailsCleanlyWithoutLeavingPartFiles() throws Exception {
        Assumptions.assumeTrue(run("ffmpeg", "-version"), "ffmpeg is not installed");
        Path dir = Files.createTempDirectory("ffmpeg");
        Path bad = dir.resolve("bad.video");
        Files.write(bad, new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 1, 2, 3});
        assertThrows(IOException.class, () -> new FfmpegProcessor("ffmpeg", Duration.ofSeconds(60))
                .process(bad, dir.resolve("t.thumb.jpg"), dir.resolve("t.small.mp4")));
        try (var files = Files.list(dir)) {
            assertEquals(1L, files.count()); // only the original is left
        }
    }

    @Test
    void missingFfmpegProgramFailsWithIoException() throws Exception {
        Path dir = Files.createTempDirectory("ffmpeg");
        assertThrows(IOException.class, () -> new FfmpegProcessor("no-such-ffmpeg-program", Duration.ofSeconds(5))
                .process(dir.resolve("a"), dir.resolve("b.thumb.jpg"), dir.resolve("c.small.mp4")));
    }
}
