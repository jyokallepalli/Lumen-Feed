package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.nio.file.Path;

/** Turns an uploaded video into a thumbnail and a smaller version. */
public interface VideoProcessor {
    void process(Path original, Path thumbnail, Path small) throws IOException;
}
