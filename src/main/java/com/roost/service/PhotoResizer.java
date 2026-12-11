package com.roost.service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * Shrinks a photo to a given width using only the JDK's image support.
 *
 * <p>A 12-megapixel photo is about 36 MB once decoded, so the decoder is asked
 * to skip pixels while reading ({@code sourceSubsampling}) and only a fraction
 * of that is ever held in memory. The result is then scaled the rest of the
 * way in halving steps, which keeps fine detail from turning into shimmer.
 */
public final class PhotoResizer {

    private static final float JPEG_QUALITY = 0.82f;

    private PhotoResizer() {}

    /**
     * Returns {@code image} as a JPEG no wider than {@code maxWidth}, with the
     * same proportions. A photo already narrower than that is re-encoded at its
     * own size, never enlarged.
     *
     * @throws IOException when the bytes are not an image the JDK can read
     */
    public static byte[] resizeToWidth(byte[] image, int maxWidth) throws IOException {
        BufferedImage decoded = decode(image, maxWidth);
        int targetWidth = Math.min(maxWidth, decoded.getWidth());
        return encodeJpeg(scale(decoded, targetWidth));
    }

    private static BufferedImage decode(byte[] image, int maxWidth) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(image))) {
            Iterator<ImageReader> readers = input == null ? null : ImageIO.getImageReaders(input);
            if (readers == null || !readers.hasNext()) {
                throw new IOException("Not an image the server can read");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int sourceWidth = reader.getWidth(0);
                // Keep at least twice the target width, so the halving below has detail to work with.
                int step = Math.max(1, sourceWidth / (maxWidth * 2));
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceSubsampling(step, step, 0, 0);
                BufferedImage decoded = reader.read(0, param);
                if (decoded == null) {
                    throw new IOException("The image has no readable frame");
                }
                return decoded;
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage scale(BufferedImage source, int targetWidth) {
        BufferedImage current = toRgb(source);
        while (current.getWidth() / 2 >= targetWidth) {
            current = redraw(current, current.getWidth() / 2, Math.max(1, current.getHeight() / 2));
        }
        if (current.getWidth() == targetWidth) {
            return current;
        }
        int targetHeight = Math.max(1, (int) Math.round(current.getHeight() * (double) targetWidth / current.getWidth()));
        return redraw(current, targetWidth, targetHeight);
    }

    /** JPEG has no transparency; flatten onto white so a transparent area is not black. */
    private static BufferedImage toRgb(BufferedImage source) {
        if (source.getType() == BufferedImage.TYPE_INT_RGB) {
            return source;
        }
        BufferedImage rgb = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
            g.drawImage(source, 0, 0, null);
        } finally {
            g.dispose();
        }
        return rgb;
    }

    private static BufferedImage redraw(BufferedImage source, int width, int height) {
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(source, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return target;
    }

    private static byte[] encodeJpeg(BufferedImage image) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
                writer.setOutput(stream);
                writer.write(null, new IIOImage(image, null, null), param);
            }
            return out.toByteArray();
        } finally {
            writer.dispose();
        }
    }
}
