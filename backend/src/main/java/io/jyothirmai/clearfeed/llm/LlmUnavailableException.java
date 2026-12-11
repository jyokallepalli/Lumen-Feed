package io.jyothirmai.clearfeed.llm;

import java.io.IOException;

/** Every provider was skipped or failed. */
public class LlmUnavailableException extends IOException {
    public LlmUnavailableException(String message) {
        super(message);
    }
}
