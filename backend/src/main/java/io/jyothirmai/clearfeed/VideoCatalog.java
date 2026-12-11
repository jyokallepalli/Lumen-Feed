package io.jyothirmai.clearfeed;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Where video details are kept. The real one is PostgreSQL; tests use a map in memory. */
public interface VideoCatalog {
    /** Records a new video as PROCESSING and returns it as stored. */
    Video insert(UUID id, UUID ownerId, String title, String contentType);

    Optional<Video> find(UUID id);

    /** One person's videos, newest first, whatever their status. */
    List<Video> findByOwner(UUID ownerId);

    /** Videos whose processing has not finished. */
    List<Video> findProcessing();

    void setStatus(UUID id, Video.Status status);
}
