package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VideoStoreTest {
    private static InputStream mp4() {
        return new ByteArrayInputStream(new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'});
    }

    private static long fileCount(Path dir) throws IOException {
        try (var files = Files.list(dir)) {
            return files.count();
        }
    }

    @Test
    void savesAnMp4UnderItsIdAndReportsTheType() throws IOException {
        Path dir = Files.createTempDirectory("clearfeed");
        VideoStore store = new VideoStore(dir);
        UUID id = UUID.randomUUID();
        assertEquals("video/mp4", store.save(id, mp4()));
        assertEquals(12L, Files.size(store.file(id)));
        assertEquals(1L, fileCount(dir)); // no temporary file left behind
    }

    @Test
    void recognisesWebmByItsFirstBytes() throws IOException {
        VideoStore store = new VideoStore(Files.createTempDirectory("clearfeed"));
        byte[] webm = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0, 0, 0, 0, 0, 0, 0, 0};
        assertEquals("video/webm", store.save(UUID.randomUUID(), new ByteArrayInputStream(webm)));
    }

    @Test
    void rejectsNonVideoAndLeavesNothingBehind() throws IOException {
        Path dir = Files.createTempDirectory("clearfeed");
        VideoStore store = new VideoStore(dir);
        assertThrows(IllegalArgumentException.class,
                () -> store.save(UUID.randomUUID(), new ByteArrayInputStream("hello world, text".getBytes())));
        assertEquals(0L, fileCount(dir));
    }

    @Test
    void deleteRemovesTheVideoAndItsDerivedFiles() throws IOException {
        Path dir = Files.createTempDirectory("clearfeed");
        VideoStore store = new VideoStore(dir);
        UUID id = UUID.randomUUID();
        store.save(id, mp4());
        Files.writeString(store.thumbnailFile(id), "x");
        Files.writeString(store.smallFile(id), "x");
        store.delete(id);
        store.delete(id); // deleting again is fine
        assertEquals(0L, fileCount(dir));
    }

    @Test
    void filesLiveInsideTheStorageFolder() throws IOException {
        Path dir = Files.createTempDirectory("clearfeed");
        VideoStore store = new VideoStore(dir);
        UUID id = UUID.randomUUID();
        assertTrue(store.file(id).startsWith(dir));
        assertTrue(store.thumbnailFile(id).startsWith(dir));
        assertTrue(store.smallFile(id).startsWith(dir));
    }
}
