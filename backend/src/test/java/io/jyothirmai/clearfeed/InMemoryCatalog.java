package io.jyothirmai.clearfeed;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A VideoCatalog that keeps everything in a map, so unit tests need no database. */
class InMemoryCatalog implements VideoCatalog {
    private final Map<UUID, Video> videos = new ConcurrentHashMap<>();

    @Override
    public Video insert(UUID id, UUID ownerId, String title, String contentType) {
        Video video = new Video(id, ownerId, title, contentType, Instant.now(), Video.Status.PROCESSING);
        videos.put(id, video);
        return video;
    }

    @Override
    public Optional<Video> find(UUID id) {
        return Optional.ofNullable(videos.get(id));
    }

    @Override
    public List<Video> findByOwner(UUID ownerId) {
        return videos.values().stream().filter(v -> v.ownerId().equals(ownerId))
                .sorted(Comparator.comparing(Video::uploadedAt).reversed()).toList();
    }

    @Override
    public List<Video> findProcessing() {
        return videos.values().stream().filter(v -> v.status() == Video.Status.PROCESSING).toList();
    }

    @Override
    public void setStatus(UUID id, Video.Status status) {
        videos.computeIfPresent(id, (k, v) ->
                new Video(v.id(), v.ownerId(), v.title(), v.contentType(), v.uploadedAt(), status));
    }

    int size() {
        return videos.size();
    }
}
