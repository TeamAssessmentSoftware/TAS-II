package sa.engine;

import java.awt.image.BufferedImage;

/** One rendered frame and its camera, whose image is reused after two frames. */
public record Frame(BufferedImage image, Camera camera, boolean loading, long number) {
}
