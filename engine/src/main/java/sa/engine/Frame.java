package sa.engine;

import java.awt.image.BufferedImage;

/**
 * One rendered globe frame and the camera that drew it. The image is reused after the next two
 * frames, so paint it on the EDT and do not keep it.
 */
public record Frame(BufferedImage image, Camera camera, boolean loading, long number) {
}
