package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VideoServiceTest {
    private static final UUID OWNER = UUID.randomUUID();

    private static InputStream mp4() {
        return new ByteArrayInputStream(new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'});
    }

    private static long fileCount(Path dir) throws IOException {
        try (var files = Files.list(dir)) {
            return files.count();
        }
    }

    @Test
    void uploadStoresTheFileRecordsTheVideoAndStartsProcessing() throws Exception {
        Path dir = Files.createTempDirectory("clearfeed");
        VideoStore store = new VideoStore(dir);
        InMemoryCatalog catalog = new InMemoryCatalog();
        List<UUID> started = new ArrayList<>();
        Video video = new VideoService(store, catalog, started::add).upload(OWNER, "  Pasta in 30 seconds ", mp4());
        assertEquals("Pasta in 30 seconds", video.title());
        assertEquals(OWNER, video.ownerId());
        assertEquals("video/mp4", video.contentType());
        assertEquals(Video.Status.PROCESSING, video.status());
        assertTrue(Files.exists(store.file(video.id())));
        assertEquals(List.of(video.id()), started); // processing is started exactly once, for this video
    }

    @Test
    void aBadTitleIsRefusedBeforeAnythingIsSaved() throws Exception {
        Path dir = Files.createTempDirectory("clearfeed");
        InMemoryCatalog catalog = new InMemoryCatalog();
        VideoService service = new VideoService(new VideoStore(dir), catalog, id -> { });
        assertThrows(IllegalArgumentException.class, () -> service.upload(OWNER, " ", mp4()));
        assertThrows(IllegalArgumentException.class, () -> service.upload(OWNER, null, mp4()));
        assertThrows(IllegalArgumentException.class, () -> service.upload(OWNER, "x".repeat(101), mp4()));
        assertEquals(0L, fileCount(dir));
        assertEquals(0, catalog.size());
    }

    @Test
    void aNonVideoLeavesNoFileAndNoRecord() throws Exception {
        Path dir = Files.createTempDirectory("clearfeed");
        InMemoryCatalog catalog = new InMemoryCatalog();
        VideoService service = new VideoService(new VideoStore(dir), catalog, id -> { });
        assertThrows(IllegalArgumentException.class,
                () -> service.upload(OWNER, "notes", new ByteArrayInputStream("just some text here".getBytes())));
        assertEquals(0L, fileCount(dir));
        assertEquals(0, catalog.size());
    }

    @Test
    void ifTheDatabaseInsertFailsTheStoredFileIsRemoved() throws Exception {
        Path dir = Files.createTempDirectory("clearfeed");
        VideoStore store = new VideoStore(dir);
        InMemoryCatalog broken = new InMemoryCatalog() {
            @Override
            public Video insert(UUID id, UUID ownerId, String title, String contentType) {
                throw new IllegalStateException("database is down");
            }
        };
        VideoService service = new VideoService(store, broken, id -> { });
        assertThrows(IllegalStateException.class, () -> service.upload(OWNER, "clip", mp4()));
        assertEquals(0L, fileCount(dir));
    }
}
