package io.jyothirmai.clearfeed.llm;

import java.util.Optional;

/** Remembers answers so the same prompt is not paid for twice. Losing an entry is always harmless. */
public interface LlmCache {
    Optional<String> get(String key);

    void put(String key, String value);
}
