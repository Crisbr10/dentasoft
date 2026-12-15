package app.dentasoft.documents.internal;

import app.dentasoft.documents.DocumentMediaType;
import app.dentasoft.documents.internal.InvalidLogoUploadException.Problem;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Checks and cleans the image of a clinic's logo (M05-T06, ADR 0036), in memory: a logo is small (2 MB at most).
 *
 * <ul>
 *   <li>{@link #inspect} accepts only a PNG or a JPEG by its content (Apache Tika's magic bytes) and reads its width
 *       and height from its header with an {@link ImageReader}, without decoding its pixels: an image of a few bytes
 *       that declares huge dimensions is refused before anything is decoded.
 *   <li>{@link #clean} decodes it, after ClamAV found nothing in it, and encodes the pixels again as a new PNG: no
 *       metadata (EXIF, GPS, text chunks, ICC profiles) nor anything appended to the file survives. Transparency is
 *       kept.
 * </ul>
 *
 * <p>Nothing is cached on disk: the streams are in memory, whatever {@link ImageIO#getUseCache()} says.
 */
final class LogoImages {

    /** The type, width and height of an accepted logo, from its header. */
    record Inspected(DocumentMediaType mediaType, int width, int height) {}

    private LogoImages() {}

    /**
     * The type and dimensions of the logo, if it is a PNG or a JPEG no larger than {@code maxWidth} × {@code
     * maxHeight} pixels. Decodes no pixels.
     *
     * @throws InvalidLogoUploadException 415 if it is not a PNG or a JPEG by its content, 422 if its header cannot be
     *     read or it is larger than allowed
     */
    static Inspected inspect(byte[] content, int maxWidth, int maxHeight) {
        DocumentMediaType type = type(content).orElseThrow(() -> new InvalidLogoUploadException(Problem.TYPE));
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            ImageReader reader = reader(type);
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new InvalidLogoUploadException(Problem.UNREADABLE);
                }
                if (width > maxWidth || height > maxHeight) {
                    throw new InvalidLogoUploadException(
                            Problem.DIMENSIONS, String.valueOf(maxWidth), String.valueOf(maxHeight));
                }
                return new Inspected(type, width, height);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof InvalidLogoUploadException refused) {
                throw refused;
            }
            // A damaged header: ImageIO reports it as IIOException, or as a runtime exception of its decoder.
            throw new InvalidLogoUploadException(Problem.UNREADABLE);
        }
    }

    /**
     * The logo decoded and encoded again as a PNG without metadata, or empty if it cannot be decoded (a CMYK JPEG, a
     * damaged file). Checks its dimensions again before decoding it.
     *
     * <p>Call it only on content ClamAV found clean: decoding is where a crafted image would attack.
     */
    static Optional<byte[]> clean(byte[] content, DocumentMediaType type, int maxWidth, int maxHeight) {
        BufferedImage decoded;
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            ImageReader reader = reader(type);
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > maxWidth || height > maxHeight) {
                    return Optional.empty();
                }
                decoded = reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
        return Optional.of(png(redrawn(decoded)));
    }

    /** The pixels alone, in a new image: with an alpha channel, so a transparent PNG stays transparent. */
    private static BufferedImage redrawn(BufferedImage decoded) {
        BufferedImage copy = new BufferedImage(decoded.getWidth(), decoded.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = copy.createGraphics();
        try {
            graphics.setComposite(AlphaComposite.Src);
            graphics.drawImage(decoded, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return copy;
    }

    private static byte[] png(BufferedImage image) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("png").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream output = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(output);
            // No metadata: only the pixels are written.
            writer.write(null, new IIOImage(image, null, null), null);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not encode the logo as PNG", e);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    private static Optional<DocumentMediaType> type(byte[] content) {
        try {
            return DocumentTypeDetector.detect(new ByteArrayInputStream(content))
                    .filter(type -> type == DocumentMediaType.PNG || type == DocumentMediaType.JPEG);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The JDK's own reader of the type: never one chosen by sniffing the content. */
    private static ImageReader reader(DocumentMediaType type) {
        String format = type == DocumentMediaType.PNG ? "png" : "jpeg";
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format);
        if (!readers.hasNext()) {
            throw new IllegalStateException("No ImageIO reader for " + format);
        }
        return readers.next();
    }
}
