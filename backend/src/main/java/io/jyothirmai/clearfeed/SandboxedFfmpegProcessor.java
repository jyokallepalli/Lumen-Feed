package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;

/**
 * Makes the thumbnail and small copy by sending the video to the sandbox service (the Go program in
 * {@code sandbox/}), which runs ffmpeg in an isolated box with no network and limits on memory, processes and
 * time. A hostile or broken file can then only hurt the box, never this server. The service replies with the
 * result's bytes, so the two sides share no folders.
 */
public class SandboxedFfmpegProcessor implements VideoProcessor {
    private final String baseUrl;
    private final String token;
    private final Duration timeout;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public SandboxedFfmpegProcessor(String baseUrl, String token, Duration timeout) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.token = token;
        this.timeout = timeout;
    }

    @Override
    public void process(Path original, Path thumbnail, Path small) throws IOException {
        fetch("thumbnail", original, thumbnail);
        fetch("small", original, small);
    }

    private void fetch(String job, Path input, Path output) throws IOException {
        Path temp = output.resolveSibling(output.getFileName() + ".part");
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/jobs/" + job))
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofFile(input))
                    .build();
            HttpResponse<Path> response;
            try {
                response = http.send(request, HttpResponse.BodyHandlers.ofFile(temp));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for the sandbox", e);
            }
            if (response.statusCode() != 200) {
                throw new IOException("The sandbox refused the " + job + " job (HTTP " + response.statusCode() + "): "
                        + errorText(temp));
            }
            if (!Files.exists(temp) || Files.size(temp) == 0) {
                throw new IOException("The sandbox returned an empty " + job);
            }
            Files.move(temp, output, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** The service's JSON error ("error" and "detail"), shortened; it never contains the upload itself. */
    private static String errorText(Path file) {
        try {
            String text = Files.readString(file).strip();
            return text.length() > 400 ? text.substring(0, 400) : text;
        } catch (IOException | RuntimeException e) {
            return "(no details)";
        }
    }
}
