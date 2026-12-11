package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Talks to a small fake standing in for the Go sandbox service. */
class SandboxedFfmpegProcessorTest {
    private record Seen(String path, String auth, String body) { }

    private HttpServer server(int status, String reply, List<Seen> seen) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            seen.add(new Seen(exchange.getRequestURI().getPath(), exchange.getRequestHeaders().getFirst("Authorization"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] bytes = (reply + exchange.getRequestURI().getPath()).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static SandboxedFfmpegProcessor processor(HttpServer server) {
        return new SandboxedFfmpegProcessor("http://127.0.0.1:" + server.getAddress().getPort() + "/", "tok-123",
                Duration.ofSeconds(5));
    }

    @Test
    void sendsTheVideoToBothJobsAndSavesWhatComesBack() throws Exception {
        List<Seen> seen = new ArrayList<>();
        HttpServer server = server(200, "result:", seen);
        try {
            Path dir = Files.createTempDirectory("sandbox");
            Path original = dir.resolve("original.mp4");
            Files.writeString(original, "THE-VIDEO");
            Path thumb = dir.resolve("thumb.jpg");
            Path small = dir.resolve("small.mp4");

            processor(server).process(original, thumb, small);

            assertEquals(List.of("/v1/jobs/thumbnail", "/v1/jobs/small"), seen.stream().map(Seen::path).toList());
            assertTrue(seen.stream().allMatch(s -> s.auth().equals("Bearer tok-123") && s.body().equals("THE-VIDEO")));
            assertEquals("result:/v1/jobs/thumbnail", Files.readString(thumb));
            assertEquals("result:/v1/jobs/small", Files.readString(small));
            try (var files = Files.list(dir)) {
                assertEquals(3L, files.count()); // original, thumb, small: no .part files left behind
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aRefusalBecomesAnIoExceptionAndLeavesNoOutput() throws Exception {
        for (int status : new int[] {422, 503, 504, 401}) {
            List<Seen> seen = new ArrayList<>();
            HttpServer server = server(status, "{\"error\":\"nope\"}", seen);
            try {
                Path dir = Files.createTempDirectory("sandbox");
                Path original = dir.resolve("original.mp4");
                Files.writeString(original, "x");
                Path thumb = dir.resolve("thumb.jpg");
                IOException e = assertThrows(IOException.class,
                        () -> processor(server).process(original, thumb, dir.resolve("small.mp4")));
                assertTrue(e.getMessage().contains("HTTP " + status), e.getMessage());
                assertTrue(e.getMessage().contains("nope"));
                assertFalse(Files.exists(thumb));
                assertEquals(1, seen.size()); // stopped at the first failure
                try (var files = Files.list(dir)) {
                    assertEquals(1L, files.count());
                }
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    void anUnreachableServiceIsAnIoException() throws Exception {
        Path dir = Files.createTempDirectory("sandbox");
        Path original = dir.resolve("original.mp4");
        Files.writeString(original, "x");
        SandboxedFfmpegProcessor nobody = new SandboxedFfmpegProcessor("http://127.0.0.1:1", "t", Duration.ofSeconds(2));
        assertThrows(IOException.class, () -> nobody.process(original, dir.resolve("t.jpg"), dir.resolve("s.mp4")));
    }
}
