package io.jyothirmai.clearfeed.llm;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Asks Claude through the Messages API. The key is sent only in the request header and never logged. */
public class AnthropicProvider implements LlmProvider {
    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final Duration timeout;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public AnthropicProvider(String baseUrl, String apiKey, String model, Duration timeout) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.timeout = timeout;
    }

    @Override
    public String name() {
        return "anthropic";
    }

    @Override
    public String complete(String system, String user) throws IOException {
        String body = "{\"model\":" + MiniJson.quote(model) + ",\"max_tokens\":300,\"system\":" + MiniJson.quote(system)
                + ",\"messages\":[{\"role\":\"user\",\"content\":" + MiniJson.quote(user) + "}]}";
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/messages"))
                .timeout(timeout)
                .header("content-type", "application/json")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode()); // the body may echo the prompt, so it is not logged
        }
        try {
            Object parsed = MiniJson.parse(response.body());
            if (parsed instanceof Map<?, ?> map && map.get("content") instanceof List<?> blocks) {
                for (Object block : blocks) {
                    if (block instanceof Map<?, ?> b && "text".equals(b.get("type")) && b.get("text") instanceof String text) {
                        return text;
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("unreadable response");
        }
        throw new IOException("response had no text");
    }
}
