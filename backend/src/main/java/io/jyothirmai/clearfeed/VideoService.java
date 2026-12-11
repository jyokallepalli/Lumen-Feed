package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

/** Accepting an upload: store the file, record the video, start processing. */
public class VideoService {
    private final VideoStore store;
    private final VideoCatalog catalog;
    private final ProcessingService processing;

    public VideoService(VideoStore store, VideoCatalog catalog, ProcessingService processing) {
        this.store = store;
        this.catalog = catalog;
        this.processing = processing;
    }

    public Video upload(UUID ownerId, String title, InputStream data) throws IOException {
        if (title == null || title.isBlank() || title.strip().length() > 100) {
            throw new IllegalArgumentException("Title must be 1 to 100 characters");
        }
        UUID id = UUID.randomUUID();
        String type = store.save(id, data);
        Video video;
        try {
            video = catalog.insert(id, ownerId, title.strip(), type);
        } catch (RuntimeException e) {
            store.delete(id); // no row means nobody could ever find this file
            throw e;
        }
        processing.submit(id);
        return video;
    }
}
