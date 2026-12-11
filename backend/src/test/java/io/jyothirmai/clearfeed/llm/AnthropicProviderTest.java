package io.jyothirmai.clearfeed.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Talks to a small fake server standing in for the Messages API, so no key or network is needed. */
class AnthropicProviderTest {
    private HttpServer server(int status, String body, AtomicReference<String> sentBody,
                              AtomicReference<String> sentKey) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            sentBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sentKey.set(exchange.getRequestHeaders().getFirst("x-api-key") + "|"
                    + exchange.getRequestHeaders().getFirst("anthropic-version"));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void sendsThePromptAndReadsTheText() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> key = new AtomicReference<>();
        HttpServer server = server(200, "{\"content\":[{\"type\":\"text\",\"text\":\"hello \\\"there\\\"\"}]}", body, key);
        try {
            AnthropicProvider provider = new AnthropicProvider(url(server), "secret-key", "some-model", Duration.ofSeconds(2));
            assertEquals("hello \"there\"", provider.complete("be brief", "say \"hi\"\nplease"));
            assertEquals("secret-key|2023-06-01", key.get());
            Map<?, ?> sent = (Map<?, ?>) MiniJson.parse(body.get());
            assertEquals("some-model", sent.get("model"));
            assertEquals("be brief", sent.get("system"));
            Map<?, ?> message = (Map<?, ?>) ((java.util.List<?>) sent.get("messages")).get(0);
            assertEquals("say \"hi\"\nplease", message.get("content"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void errorStatusesAndOddResponsesBecomeIoExceptionsWithoutEchoingTheBody() throws Exception {
        for (String[] c : new String[][] {{"429", "{\"error\":\"secret prompt echo\"}"}, {"200", "not json"},
                {"200", "{\"content\":[]}"}}) {
            HttpServer server = server(Integer.parseInt(c[0]), c[1], new AtomicReference<>(), new AtomicReference<>());
            try {
                AnthropicProvider provider = new AnthropicProvider(url(server), "k", "m", Duration.ofSeconds(2));
                IOException e = assertThrows(IOException.class, () -> provider.complete("s", "u"));
                assertTrue(!e.getMessage().contains("secret prompt echo"));
            } finally {
                server.stop(0);
            }
        }
    }
}
