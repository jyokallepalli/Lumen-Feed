package io.jyothirmai.clearfeed.llm;

import java.util.List;

/** A clearer title and a few tags for a video, and which provider wrote them ("local" means the built-in rules). */
public record Description(String title, List<String> tags, String provider) { }
