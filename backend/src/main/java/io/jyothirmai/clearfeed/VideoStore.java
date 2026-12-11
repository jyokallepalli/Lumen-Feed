package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.UUID;

/** Keeps the video files on local disk. Their details live in the database (VideoCatalog). */
public class VideoStore {
    private static final byte[] WEBM_MAGIC = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3};
    private final Path dir;

    public VideoStore(Path dir) throws IOException {
        this.dir = Files.createDirectories(dir);
    }

    /**
     * Saves the upload under the given id and returns its content type, found by reading the
     * file's first bytes (the browser's declared type is not trusted). Anything that is not
     * MP4 or WebM is refused and nothing is left behind.
     */
    public String save(UUID id, InputStream data) throws IOException {
        Path temp = dir.resolve(id + ".part");
        try {
            Files.copy(data, temp);
            String type = detectType(temp);
            Files.move(temp, file(id), StandardCopyOption.ATOMIC_MOVE);
            return type;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Removes everything stored for a video. Used when recording the video in the database fails. */
    public void delete(UUID id) {
        for (Path path : new Path[] {file(id), thumbnailFile(id), smallFile(id)}) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                // best effort: a leftover file is harmless
            }
        }
    }

    public Path file(UUID id) {
        return dir.resolve(id + ".video");
    }

    public Path thumbnailFile(UUID id) {
        return dir.resolve(id + ".thumb.jpg");
    }

    public Path smallFile(UUID id) {
        return dir.resolve(id + ".small.mp4");
    }

    private static String detectType(Path path) throws IOException {
        byte[] head;
        try (InputStream in = Files.newInputStream(path)) {
            head = in.readNBytes(12);
        }
        if (head.length == 12 && new String(head, 4, 4, StandardCharsets.US_ASCII).equals("ftyp")) {
            return "video/mp4";
        }
        if (head.length >= 4 && Arrays.equals(Arrays.copyOf(head, 4), WEBM_MAGIC)) {
            return "video/webm";
        }
        throw new IllegalArgumentException("Only MP4 or WebM videos are accepted");
    }
}
