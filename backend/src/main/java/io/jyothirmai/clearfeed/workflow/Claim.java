package io.jyothirmai.clearfeed.workflow;

import java.util.Map;
import java.util.UUID;

/**
 * Permission to work on one run's current step for a limited time. The token proves who holds it: only the
 * holder's result is accepted, so a slow worker that lost its claim cannot overwrite the new owner's work.
 */
public record Claim(Run run, UUID token, Map<String, String> outputs) { }
