package app.dentasoft.documents;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** Images made up for the tests of the clinic's logo (M05-T06): never a real logo. */
public final class TestLogos {

    /** What a test hides in a logo's metadata or after its end: it must never reach the clean copy. */
    public static final String HIDDEN = "GPSLatitude 40.4168 dentasoft-hidden";

    private TestLogos() {}

    /** An opaque PNG, half red and half blue. */
    public static byte[] png(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, width, height);
        graphics.setColor(Color.BLUE);
        graphics.fillRect(0, 0, Math.max(1, width / 2), height);
        graphics.dispose();
        return encode(image, "png");
    }

    /** A PNG with an alpha channel: (0,0) fully transparent, (1,0) half transparent green, the rest opaque red. */
    public static byte[] transparentPng() {
        BufferedImage image = new BufferedImage(4, 2, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 2; y++) {
                image.setRGB(x, y, 0xFFFF0000);
            }
        }
        image.setRGB(0, 0, 0x00000000);
        image.setRGB(1, 0, 0x8000FF00);
        return encode(image, "png");
    }

    /** A palette PNG whose index 0 is transparent (a {@code tRNS} chunk): (0,0) uses it, the rest is opaque blue. */
    public static byte[] palettePngWithTransparentIndex() {
        byte[] reds = {0, 0};
        byte[] greens = {0, 0};
        byte[] blues = {0, (byte) 255};
        IndexColorModel palette = new IndexColorModel(1, 2, reds, greens, blues, 0);
        BufferedImage image = new BufferedImage(3, 3, BufferedImage.TYPE_BYTE_BINARY, palette);
        WritableRaster raster = image.getRaster();
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                raster.setSample(x, y, 0, 1);
            }
        }
        raster.setSample(0, 0, 0, 0);
        return encode(image, "png");
    }

    /** An opaque JPEG, plain grey. */
    public static byte[] jpeg(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.GRAY);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        return encode(image, "jpeg");
    }

    /** A JPEG with four channels and an Adobe segment, as CMYK JPEGs from image editors are. */
    public static byte[] cmykJpeg() {
        WritableRaster raster = Raster.createInterleavedRaster(java.awt.image.DataBuffer.TYPE_BYTE, 8, 8, 4, null);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream output = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(output);
            writer.write(null, new IIOImage(raster, null, null), null);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        // An Adobe segment (APP14) with transform 0, as CMYK JPEGs from image editors carry, right after the start.
        byte[] jpeg = bytes.toByteArray();
        byte[] adobe = {(byte) 0xFF, (byte) 0xEE, 0, 14, 'A', 'd', 'o', 'b', 'e', 0, 100, 0, 0, 0, 0, 0};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.writeBytes(adobe);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    /**
     * A PNG of a few bytes whose header says {@code width} × {@code height}: decoding it would need gigabytes. Its
     * pixel data is a single compressed row of zeros.
     */
    public static byte[] pngBomb(int width, int height) {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        ByteBuffer header = ByteBuffer.allocate(13);
        header.putInt(width)
                .putInt(height)
                .put((byte) 8)
                .put((byte) 2)
                .put((byte) 0)
                .put((byte) 0)
                .put((byte) 0);
        chunk(png, "IHDR", header.array());
        Deflater deflater = new Deflater();
        deflater.setInput(new byte[1024]);
        deflater.finish();
        byte[] compressed = new byte[1024];
        int length = deflater.deflate(compressed);
        deflater.end();
        chunk(png, "IDAT", Arrays.copyOf(compressed, length));
        chunk(png, "IEND", new byte[0]);
        return png.toByteArray();
    }

    /** A small JPEG whose frame header (SOF0) says {@code width} × {@code height} instead. */
    public static byte[] jpegBomb(int width, int height) {
        byte[] jpeg = jpeg(8, 8);
        for (int i = 2; i + 8 < jpeg.length; i++) {
            if ((jpeg[i] & 0xFF) == 0xFF && (jpeg[i + 1] & 0xFF) == 0xC0) {
                // FF C0, length (2), precision (1), height (2), width (2).
                jpeg[i + 5] = (byte) (height >> 8);
                jpeg[i + 6] = (byte) height;
                jpeg[i + 7] = (byte) (width >> 8);
                jpeg[i + 8] = (byte) width;
                return jpeg;
            }
        }
        throw new IllegalStateException("No SOF0 in the JPEG");
    }

    /** A JPEG coded with arithmetic coding (SOF9), which the JDK cannot read. */
    public static byte[] arithmeticJpeg() {
        byte[] jpeg = jpeg(8, 8);
        for (int i = 2; i + 1 < jpeg.length; i++) {
            if ((jpeg[i] & 0xFF) == 0xFF && (jpeg[i + 1] & 0xFF) == 0xC0) {
                jpeg[i + 1] = (byte) 0xC9;
                return jpeg;
            }
        }
        throw new IllegalStateException("No SOF0 in the JPEG");
    }

    /** The PNG with {@link #HIDDEN} in a text chunk before its end and again appended after it. */
    public static byte[] withHiddenContent(byte[] png) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int iend = png.length - 12;
        out.write(png, 0, iend);
        chunk(out, "tEXt", ("Comment\0" + HIDDEN).getBytes(StandardCharsets.ISO_8859_1));
        out.write(png, iend, 12);
        out.writeBytes(HIDDEN.getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }

    /** The JPEG with an EXIF segment (APP1) holding {@link #HIDDEN} right after its start, and appended after its end. */
    public static byte[] withExif(byte[] jpeg) {
        byte[] exif = ("Exif\0\0" + HIDDEN).getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.write(0xFF);
        out.write(0xE1);
        out.write((exif.length + 2) >> 8);
        out.write(exif.length + 2);
        out.writeBytes(exif);
        out.write(jpeg, 2, jpeg.length - 2);
        out.writeBytes(HIDDEN.getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }

    /** Whether {@code bytes} hold {@link #HIDDEN} anywhere. */
    public static boolean holdsHiddenContent(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1).contains(HIDDEN);
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(name);
        out.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    private static byte[] encode(BufferedImage image, String format) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(image, format, bytes)) {
                throw new IllegalStateException("No ImageIO writer for " + format);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
