package es.crisbr.dentasoft.shared;

import java.util.Objects;
import org.springframework.http.HttpMethod;
import org.springframework.util.unit.DataSize;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * A larger request body allowed on one route, instead of {@code dentasoft.http.max-request-body-size} (1 MB). A module
 * that receives files declares it as a bean; every other route keeps the general limit. The body is still counted as
 * it arrives: a declared length over the limit is rejected before reading anything, and a body that grows past it is
 * cut.
 *
 * @param method the method of the route
 * @param path the route, as a Spring path pattern ({@code /api/v1/clinic/patients/{id}/documents})
 * @param maxSize the largest body accepted there
 */
public record RequestBodyLimit(HttpMethod method, String path, DataSize maxSize) {

    public RequestBodyLimit {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(maxSize, "maxSize");
        if (maxSize.toBytes() <= 0) {
            throw new IllegalArgumentException("The limit of " + path + " must be positive");
        }
    }

    /** The route as a parsed pattern. */
    public PathPattern pattern() {
        return PathPatternParser.defaultInstance.parse(path);
    }
}
