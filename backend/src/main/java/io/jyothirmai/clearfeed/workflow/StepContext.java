package io.jyothirmai.clearfeed.workflow;

import java.util.Map;
import java.util.UUID;

/**
 * What a step can see: which run it belongs to, what the run is about (for example a video id), and the
 * outputs of the steps that already succeeded, by step name.
 */
public record StepContext(UUID runId, String subject, Map<String, String> outputs) {
    public StepContext {
        outputs = Map.copyOf(outputs);
    }
}
