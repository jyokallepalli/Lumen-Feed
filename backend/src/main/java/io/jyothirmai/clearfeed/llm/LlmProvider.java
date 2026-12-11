package io.jyothirmai.clearfeed.llm;

import java.io.IOException;

/** One place that can answer a prompt: a hosted model, or a local fallback. */
public interface LlmProvider {
    String name();

    /** Throws IOException when the provider is unreachable, slow or answers with an error. */
    String complete(String system, String user) throws IOException;
}
