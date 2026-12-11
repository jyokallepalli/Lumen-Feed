package io.jyothirmai.clearfeed;

/**
 * One line of "Why am I seeing this?". "points" is how much this reason added to the video's
 * score (negative when it pushed the video down), so the reasons add up to the whole ranking.
 */
public record Reason(String factor, String text, int points) { }
