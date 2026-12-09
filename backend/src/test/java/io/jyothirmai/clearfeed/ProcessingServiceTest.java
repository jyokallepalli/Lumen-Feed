package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProcessingServiceTest {
    private static Video upload(VideoStore store, String title) throws IOException {
        return store.save(title, new ByteArrayInputStream(
                new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'}));
    }

    private static VideoStore newStore() throws IOException {
        return new VideoStore(Files.createTempDirectory("clearfeed"));
    }

    @Test
    void successfulJobMarksVideoReady() throws Exception {
        VideoStore store = newStore();
        Video video = upload(store, "ok");
        try (ProcessingService service = new ProcessingService(store, (in, thumb, small) -> { }, 1)) {
            service.submit(video.id()).get();
        }
        assertEquals(Video.Status.READY, store.find(video.id()).orElseThrow().status());
    }

    @Test
    void failingJobMarksVideoFailedAndKeepsServiceAlive() throws Exception {
        VideoStore store = newStore();
        Video bad = upload(store, "bad");
        Video good = upload(store, "good");
        VideoProcessor flaky = (in, thumb, small) -> {
            if (in.equals(store.file(bad.id()))) {
                throw new IOException("boom");
            }
        };
        try (ProcessingService service = new ProcessingService(store, flaky, 1)) {
            service.submit(bad.id()).get();
            service.submit(good.id()).get();
        }
        assertEquals(Video.Status.FAILED, store.find(bad.id()).orElseThrow().status());
        assertEquals(Video.Status.READY, store.find(good.id()).orElseThrow().status());
    }

    @Test
    void recoverRestartsOnlyUnfinishedVideos() throws Exception {
        VideoStore store = newStore();
        Video unfinished = upload(store, "unfinished");
        Video done = upload(store, "done");
        store.setStatus(done.id(), Video.Status.READY);
        AtomicInteger runs = new AtomicInteger();
        ProcessingService service = new ProcessingService(store, (in, thumb, small) -> { runs.incrementAndGet(); }, 1);
        assertEquals(1, service.recover());
        service.close(); // waits for the queued job
        assertEquals(1, runs.get());
        assertEquals(Video.Status.READY, store.find(unfinished.id()).orElseThrow().status());
    }
}
