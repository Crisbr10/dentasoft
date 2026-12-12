package app.dentasoft.documents.internal;

import com.openhtmltopdf.extend.FSStream;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The only resources a PDF template reaches (M05-T04, ADR 0035): files of its own classpath folder {@value
 * #TEMPLATE_FOLDER} and the clinic's logo of the request, under the scheme {@value #SCHEME}.
 *
 * <p>Every URI of a template, its CSS ({@code url()}, {@code @import}, {@code @font-face}) and its images goes through
 * {@link #resolve}, which refuses any other scheme ({@code http}, {@code https}, {@code file}, {@code data}, {@code
 * jar}, {@code classpath}…), absolute paths and relative paths that leave the folder. The renderer asks {@link
 * #allowedBeforeResolving} and {@link #allowedAfterResolving} too, and {@link #open} checks the URI again: three locks,
 * so one mistake does not open the network or the disk.
 *
 * <p>One instance per document: it holds the logo of its request.
 */
final class PdfResources {

    /** The scheme of the resources of a template. */
    static final String SCHEME = "dentasoft-pdf";

    /** The base URI of every document: its folder. */
    static final String BASE_URI = SCHEME + ":/";

    /** The classpath folder of the templates and their resources. */
    static final String TEMPLATE_FOLDER = "templates/pdf/";

    /** The relative URI of the clinic's logo: never read from the classpath. */
    static final String LOGO = "clinic-logo";

    private static final Pattern ANY_SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:");
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*|\\.|\\.\\.");
    private static final Set<String> SERVED_EXTENSIONS = Set.of("css", "png", "jpg", "jpeg");
    private static final FSStream NOTHING = stream(null);

    private final ClassLoader classLoader;
    private final byte[] logo;

    PdfResources(ClassLoader classLoader, byte[] logo) {
        this.classLoader = classLoader;
        this.logo = logo;
    }

    /**
     * The URI of {@code uri} relative to {@code baseUri}, or {@code null} if it is not a resource of the template
     * folder: the renderer then loads nothing.
     */
    static String resolve(String baseUri, String uri) {
        if (uri == null) {
            return null;
        }
        if (uri.equals(BASE_URI)) {
            return BASE_URI;
        }
        String path;
        if (uri.startsWith(BASE_URI)) {
            path = uri.substring(BASE_URI.length());
        } else if (ANY_SCHEME.matcher(uri).find() || uri.startsWith("/") || uri.startsWith("\\")) {
            return null;
        } else {
            String directory = directoryOf(baseUri);
            if (directory == null) {
                return null;
            }
            path = directory + uri;
        }
        String normalized = normalize(path);
        return normalized == null ? null : BASE_URI + normalized;
    }

    /** Whether the renderer may resolve {@code uri}: no URI of another scheme even reaches the resolver. */
    boolean allowedBeforeResolving(String uri, ExternalResourceType type) {
        return uri != null
                && (uri.startsWith(BASE_URI) || !ANY_SCHEME.matcher(uri).find());
    }

    /** Whether the renderer may load the resolved {@code uri}: only a resource of the template folder. */
    boolean allowedAfterResolving(String uri, ExternalResourceType type) {
        return uri != null && uri.startsWith(BASE_URI) && uri.equals(resolve(BASE_URI, uri));
    }

    /** The content of {@code uri}: the logo, a served file of the template folder, or nothing. */
    FSStream open(String uri) {
        if (uri == null || !allowedAfterResolving(uri, null) || uri.equals(BASE_URI)) {
            return NOTHING;
        }
        String path = uri.substring(BASE_URI.length());
        if (path.equals(LOGO)) {
            return stream(logo);
        }
        return stream(classpath(path));
    }

    /** The stream of a refused protocol: nothing, without opening a connection or a file. */
    static FSStream refuse(String uri) {
        return NOTHING;
    }

    private byte[] classpath(String path) {
        int dot = path.lastIndexOf('.');
        if (dot < 0 || !SERVED_EXTENSIONS.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT))) {
            return null;
        }
        try (InputStream in = classLoader.getResourceAsStream(TEMPLATE_FOLDER + path)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String directoryOf(String baseUri) {
        if (BASE_URI.equals(baseUri)) {
            return "";
        }
        String base = resolve(BASE_URI, baseUri);
        if (base == null || base.equals(BASE_URI)) {
            return null;
        }
        String path = base.substring(BASE_URI.length());
        return path.substring(0, path.lastIndexOf('/') + 1);
    }

    private static String normalize(String path) {
        Deque<String> segments = new ArrayDeque<>();
        for (String segment : path.split("/", -1)) {
            if (!SEGMENT.matcher(segment).matches()) {
                return null;
            }
            if (segment.equals("..")) {
                if (segments.isEmpty()) {
                    return null;
                }
                segments.removeLast();
            } else if (!segment.equals(".")) {
                segments.addLast(segment);
            }
        }
        return segments.isEmpty() ? null : String.join("/", segments);
    }

    private static FSStream stream(byte[] content) {
        return new FSStream() {
            @Override
            public InputStream getStream() {
                return content == null ? null : new ByteArrayInputStream(content);
            }

            @Override
            public Reader getReader() {
                return content == null
                        ? null
                        : new InputStreamReader(new ByteArrayInputStream(content), StandardCharsets.UTF_8);
            }
        };
    }
}
