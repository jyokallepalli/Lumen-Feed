package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;

/** Keeps videos and their details on local disk. A database replaces this in step 3. */
public class VideoStore {
    private static final byte[] WEBM_MAGIC = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3};
    private final Path dir;

    public VideoStore(Path dir) throws IOException {
        this.dir = Files.createDirectories(dir);
    }

    public Video save(String title, InputStream data) throws IOException {
        if (title == null || title.isBlank() || title.length() > 100) {
            throw new IllegalArgumentException("Title must be 1 to 100 characters");
        }
        String id = UUID.randomUUID().toString();
        Path temp = dir.resolve(id + ".part");
        try {
            Files.copy(data, temp);
            Video video = new Video(id, title.strip(), detectType(temp), Instant.now(), Video.Status.PROCESSING);
            Files.move(temp, file(id), StandardCopyOption.ATOMIC_MOVE);
            writeDetails(video); // written last, so a listed video always has its file
            return video;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public List<Video> list() throws IOException {
        List<Video> videos = new ArrayList<>();
        try (var paths = Files.newDirectoryStream(dir, "*.properties")) {
            for (Path path : paths) {
                videos.add(read(path));
            }
        }
        videos.sort(Comparator.comparing(Video::uploadedAt).reversed());
        return videos;
    }

    public Optional<Video> find(String id) throws IOException {
        // Only exact IDs from our own listing match, so a crafted path cannot escape the folder.
        return list().stream().filter(v -> v.id().equals(id)).findFirst();
    }

    public Path file(String id) {
        return dir.resolve(id + ".video");
    }

    public Path thumbnailFile(String id) {
        return dir.resolve(id + ".thumb.jpg");
    }

    public Path smallFile(String id) {
        return dir.resolve(id + ".small.mp4");
    }

    /** Only the worker thread that owns a video changes its status, so no locking is needed yet. */
    public void setStatus(String id, Video.Status status) throws IOException {
        Video video = find(id).orElseThrow(() -> new IOException("Unknown video " + id));
        writeDetails(new Video(video.id(), video.title(), video.contentType(), video.uploadedAt(), status));
    }

    /** Checks the file's first bytes; the browser's declared type is not trusted. */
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

    private void writeDetails(Video video) throws IOException {
        Properties p = new Properties();
        p.setProperty("id", video.id());
        p.setProperty("title", video.title());
        p.setProperty("contentType", video.contentType());
        p.setProperty("uploadedAt", video.uploadedAt().toString());
        p.setProperty("status", video.status().name());
        Path temp = dir.resolve(video.id() + ".meta");
        try (Writer out = Files.newBufferedWriter(temp)) {
            p.store(out, null);
        }
        Files.move(temp, dir.resolve(video.id() + ".properties"), StandardCopyOption.ATOMIC_MOVE);
    }

    private static Video read(Path path) throws IOException {
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(path)) {
            p.load(in);
        }
        // Videos saved by step 1 have no status; treating them as PROCESSING upgrades them on startup.
        Video.Status status = Video.Status.valueOf(p.getProperty("status", "PROCESSING"));
        return new Video(p.getProperty("id"), p.getProperty("title"),
                p.getProperty("contentType"), Instant.parse(p.getProperty("uploadedAt")), status);
    }
}
