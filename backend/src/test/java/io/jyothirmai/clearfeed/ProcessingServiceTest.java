package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProcessingServiceTest {
    private static final UUID OWNER = UUID.randomUUID();

    private static Video upload(VideoStore store, VideoCatalog catalog, String title) throws IOException {
        UUID id = UUID.randomUUID();
        String type = store.save(id, new ByteArrayInputStream(
                new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'}));
        return catalog.insert(id, OWNER, title, type);
    }

    private static VideoStore newStore() throws IOException {
        return new VideoStore(Files.createTempDirectory("clearfeed"));
    }

    @Test
    void successfulJobMarksVideoReady() throws Exception {
        VideoStore store = newStore();
        InMemoryCatalog catalog = new InMemoryCatalog();
        Video video = upload(store, catalog, "ok");
        try (ProcessingService service = new ProcessingService(store, catalog, (in, thumb, small) -> { }, 1)) {
            service.submit(video.id()).get();
        }
        assertEquals(Video.Status.READY, catalog.find(video.id()).orElseThrow().status());
    }

    @Test
    void failingJobMarksVideoFailedAndKeepsServiceAlive() throws Exception {
        VideoStore store = newStore();
        InMemoryCatalog catalog = new InMemoryCatalog();
        Video bad = upload(store, catalog, "bad");
        Video good = upload(store, catalog, "good");
        VideoProcessor flaky = (in, thumb, small) -> {
            if (in.equals(store.file(bad.id()))) {
                throw new IOException("boom");
            }
        };
        try (ProcessingService service = new ProcessingService(store, catalog, flaky, 1)) {
            service.submit(bad.id()).get();
            service.submit(good.id()).get();
        }
        assertEquals(Video.Status.FAILED, catalog.find(bad.id()).orElseThrow().status());
        assertEquals(Video.Status.READY, catalog.find(good.id()).orElseThrow().status());
    }

    @Test
    void recoverRestartsOnlyUnfinishedVideos() throws Exception {
        VideoStore store = newStore();
        InMemoryCatalog catalog = new InMemoryCatalog();
        Video unfinished = upload(store, catalog, "unfinished");
        Video done = upload(store, catalog, "done");
        catalog.setStatus(done.id(), Video.Status.READY);
        AtomicInteger runs = new AtomicInteger();
        ProcessingService service = new ProcessingService(store, catalog, (in, thumb, small) -> { runs.incrementAndGet(); }, 1);
        assertEquals(1, service.recover());
        service.close(); // waits for the queued job
        assertEquals(1, runs.get());
        assertEquals(Video.Status.READY, catalog.find(unfinished.id()).orElseThrow().status());
    }
}
