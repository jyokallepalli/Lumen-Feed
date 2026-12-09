package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/videos")
public class VideoController {
    private final VideoStore store;
    private final ProcessingService processing;

    public VideoController(VideoStore store, ProcessingService processing) {
        this.store = store;
        this.processing = processing;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Video upload(@RequestParam("title") String title,
                        @RequestParam("file") MultipartFile file) throws IOException {
        try (InputStream in = file.getInputStream()) {
            Video video = store.save(title, in);
            processing.submit(video.id());
            return video;
        }
    }

    @GetMapping
    public List<Video> list() throws IOException {
        return store.list();
    }

    // Returning a Resource lets Spring answer Range requests, which players use to seek.
    @GetMapping("/{id}/stream")
    public ResponseEntity<Resource> stream(@PathVariable("id") String id) throws IOException {
        Video video = store.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        boolean useSmall = video.status() == Video.Status.READY && Files.exists(store.smallFile(id));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(useSmall ? "video/mp4" : video.contentType()))
                .body(new FileSystemResource(useSmall ? store.smallFile(id) : store.file(id)));
    }

    @GetMapping("/{id}/thumbnail")
    public ResponseEntity<Resource> thumbnail(@PathVariable("id") String id) throws IOException {
        Video video = store.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!Files.exists(store.thumbnailFile(video.id()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)))
                .body(new FileSystemResource(store.thumbnailFile(video.id())));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
