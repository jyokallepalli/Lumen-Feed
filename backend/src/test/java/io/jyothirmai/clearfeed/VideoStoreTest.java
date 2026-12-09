package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

class VideoStoreTest {
    private static InputStream mp4() {
        return new ByteArrayInputStream(new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'});
    }

    private static VideoStore newStore() throws IOException {
        return new VideoStore(Files.createTempDirectory("clearfeed"));
    }

    @Test
    void savedVideoCanBeListedAndFound() throws IOException {
        VideoStore store = newStore();
        Video saved = store.save("  Pasta in 30 seconds ", mp4());
        assertEquals("Pasta in 30 seconds", saved.title());
        assertEquals("video/mp4", saved.contentType());
        assertEquals(Video.Status.PROCESSING, saved.status());
        assertEquals(saved, store.find(saved.id()).orElseThrow());
        assertEquals(12L, Files.size(store.file(saved.id())));
    }

    @Test
    void detailsAndStatusSurviveARestart() throws IOException {
        var dir = Files.createTempDirectory("clearfeed");
        VideoStore first = new VideoStore(dir);
        Video saved = first.save("Café ☕", mp4());
        first.setStatus(saved.id(), Video.Status.READY);
        Video reloaded = new VideoStore(dir).list().get(0);
        assertEquals(saved.id(), reloaded.id());
        assertEquals("Café ☕", reloaded.title());
        assertEquals(Video.Status.READY, reloaded.status());
    }

    @Test
    void videoWithoutStatusFromStepOneCountsAsUnprocessed() throws IOException {
        var dir = Files.createTempDirectory("clearfeed");
        Files.writeString(dir.resolve("old.properties"),
                "id=old\ntitle=Old clip\ncontentType=video/mp4\nuploadedAt=2026-12-08T00\\:00\\:00Z\n");
        assertEquals(Video.Status.PROCESSING, new VideoStore(dir).find("old").orElseThrow().status());
    }

    @Test
    void rejectsNonVideoAndLeavesNothingBehind() throws IOException {
        var dir = Files.createTempDirectory("clearfeed");
        VideoStore store = new VideoStore(dir);
        assertThrows(IllegalArgumentException.class,
                () -> store.save("notes", new ByteArrayInputStream("hello world, text".getBytes())));
        try (var files = Files.list(dir)) {
            assertEquals(0L, files.count());
        }
    }

    @Test
    void rejectsBlankTitle() throws IOException {
        VideoStore store = newStore();
        assertThrows(IllegalArgumentException.class, () -> store.save(" ", mp4()));
    }

    @Test
    void unknownIdIsNotFound() throws IOException {
        assertEquals(true, newStore().find("../../etc/passwd").isEmpty());
    }
}
