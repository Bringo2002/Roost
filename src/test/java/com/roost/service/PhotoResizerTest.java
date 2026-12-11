package com.roost.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.GradientPaint;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhotoResizerTest {

    private static byte[] encode(int width, int height, String format, int type) throws IOException {
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D g = image.createGraphics();
        g.setPaint(new GradientPaint(0, 0, Color.RED, width, height, Color.BLUE));
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private static BufferedImage decode(byte[] bytes) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(bytes));
    }

    private static byte[] jpeg(int width, int height) throws IOException {
        return encode(width, height, "jpg", BufferedImage.TYPE_INT_RGB);
    }

    @Test
    @DisplayName("a large landscape photo is scaled to the target width, keeping its proportions")
    void landscapeIsScaledDown() throws IOException {
        byte[] original = jpeg(4000, 3000);

        BufferedImage thumb = decode(PhotoResizer.resizeToWidth(original, 640));

        assertEquals(640, thumb.getWidth());
        assertEquals(480, thumb.getHeight());
    }

    @Test
    @DisplayName("a portrait photo is limited by its width, so it stays taller than wide")
    void portraitKeepsItsProportions() throws IOException {
        BufferedImage thumb = decode(PhotoResizer.resizeToWidth(jpeg(3000, 4000), 640));

        assertEquals(640, thumb.getWidth());
        assertEquals(853, thumb.getHeight());
    }

    @Test
    @DisplayName("a photo already narrower than the target is not enlarged")
    void smallPhotoIsNotEnlarged() throws IOException {
        BufferedImage thumb = decode(PhotoResizer.resizeToWidth(jpeg(300, 200), 640));

        assertEquals(300, thumb.getWidth());
        assertEquals(200, thumb.getHeight());
    }

    @Test
    @DisplayName("a photo just over the target is brought down to it")
    void justOverTheTarget() throws IOException {
        BufferedImage thumb = decode(PhotoResizer.resizeToWidth(jpeg(700, 500), 640));

        assertEquals(640, thumb.getWidth());
        assertEquals(457, thumb.getHeight());
    }

    @Test
    @DisplayName("the thumbnail is a JPEG, and far smaller than the original")
    void thumbnailIsAMuchSmallerJpeg() throws IOException {
        byte[] original = jpeg(4000, 3000);

        byte[] thumb = PhotoResizer.resizeToWidth(original, 640);

        assertEquals((byte) 0xFF, thumb[0]);
        assertEquals((byte) 0xD8, thumb[1]);
        assertTrue(thumb.length < original.length, "thumbnail " + thumb.length + " vs original " + original.length);
    }

    @Test
    @DisplayName("a transparent PNG is flattened onto white rather than turning black")
    void transparencyBecomesWhite() throws IOException {
        BufferedImage clear = new BufferedImage(1000, 1000, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(clear, "png", out);

        BufferedImage thumb = decode(PhotoResizer.resizeToWidth(out.toByteArray(), 640));

        Color corner = new Color(thumb.getRGB(10, 10));
        assertTrue(corner.getRed() > 240 && corner.getGreen() > 240 && corner.getBlue() > 240, "corner was " + corner);
    }

    @Test
    @DisplayName("bytes that are not an image are refused")
    void garbageIsRefused() {
        assertThrows(IOException.class, () -> PhotoResizer.resizeToWidth(new byte[] {1, 2, 3, 4}, 640));
        assertThrows(IOException.class, () -> PhotoResizer.resizeToWidth(new byte[0], 640));
    }
}
