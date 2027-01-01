package dev.nexobedrock.bedrock;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;

/** Private ARGB cell, independent of the source PNG name, palette and sheet stride. */
final class GlyphBitmap {
    private final BufferedImage image;
    private final int hash;

    GlyphBitmap(BufferedImage source) {
        image = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        hash = 31 * (31 * width() + height()) + Arrays.hashCode(pixels());
    }

    int width() {
        return image.getWidth();
    }

    int height() {
        return image.getHeight();
    }

    void draw(Graphics2D target, int x, int y, int width, int height) {
        target.drawImage(image, x, y, width, height, null);
    }

    private int[] pixels() {
        return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof GlyphBitmap that
                && hash == that.hash && width() == that.width() && height() == that.height()
                && Arrays.equals(pixels(), that.pixels());
    }

    @Override
    public int hashCode() {
        return hash;
    }
}
