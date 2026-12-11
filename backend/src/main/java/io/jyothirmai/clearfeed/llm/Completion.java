package io.jyothirmai.clearfeed.llm;

/** An answer, who gave it, and whether it came from the cache. */
public record Completion(String text, String provider, boolean cached) { }
