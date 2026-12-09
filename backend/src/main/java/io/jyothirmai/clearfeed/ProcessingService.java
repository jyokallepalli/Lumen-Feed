package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Runs processing jobs on a small thread pool. A job is just "the video's status is PROCESSING",
 * so after a restart, recover() finds unfinished work again. Step 6 replaces this with a real engine.
 */
public class ProcessingService implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(ProcessingService.class.getName());

    private final VideoStore store;
    private final VideoProcessor processor;
    private final ExecutorService pool;

    public ProcessingService(VideoStore store, VideoProcessor processor, int threads) {
        this.store = store;
        this.processor = processor;
        this.pool = Executors.newFixedThreadPool(threads);
    }

    public Future<?> submit(String id) {
        return pool.submit(() -> run(id));
    }

    /** Queues every video that never finished processing. */
    public int recover() throws IOException {
        int count = 0;
        for (Video video : store.list()) {
            if (video.status() == Video.Status.PROCESSING) {
                submit(video.id());
                count++;
            }
        }
        return count;
    }

    private void run(String id) {
        try {
            processor.process(store.file(id), store.thumbnailFile(id), store.smallFile(id));
            store.setStatus(id, Video.Status.READY);
        } catch (Exception e) {
            LOG.log(System.Logger.Level.ERROR, "Processing failed for video " + id, e);
            try {
                store.setStatus(id, Video.Status.FAILED);
            } catch (IOException io) {
                LOG.log(System.Logger.Level.ERROR, "Could not record failure for " + id, io);
            }
        }
    }

    /** Lets running jobs finish (up to a minute), so a clean shutdown does not mark them failed. */
    @Override
    public void close() {
        pool.shutdown();
        try {
            if (!pool.awaitTermination(60, java.util.concurrent.TimeUnit.SECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
