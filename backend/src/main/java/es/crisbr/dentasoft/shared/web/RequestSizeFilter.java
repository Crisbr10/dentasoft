package es.crisbr.dentasoft.shared.web;

import es.crisbr.dentasoft.shared.RequestBodyLimit;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.util.pattern.PathPattern;

/**
 * Rejects with 413 the requests whose body exceeds {@code dentasoft.http.max-request-body-size}, or the larger limit a
 * {@link RequestBodyLimit} gives its route (a file upload, M05-T02).
 *
 * <p>A declared {@code Content-Length} is checked before reading anything. Bodies without one (chunked) are counted
 * while they are read, and reading fails as soon as the limit is passed. Every body is limited, multipart included:
 * the application has no multipart endpoint, and Spring's multipart support is off ({@code
 * spring.servlet.multipart.enabled}) so no upload is ever written to a temporary file. Form posts are also limited
 * by Tomcat's {@code max-http-form-post-size}.
 */
class RequestSizeFilter extends OncePerRequestFilter {

    private final long maxBytes;
    private final List<Route> routes;
    private final HandlerExceptionResolver exceptionResolver;

    RequestSizeFilter(long maxBytes, List<RequestBodyLimit> limits, HandlerExceptionResolver exceptionResolver) {
        this.maxBytes = maxBytes;
        this.routes = limits.stream()
                .map(limit -> new Route(
                        limit.method().name(), limit.pattern(), limit.maxSize().toBytes()))
                .toList();
        this.exceptionResolver = exceptionResolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long limit = limitOf(request);
        if (request.getContentLengthLong() > limit) {
            ModelAndView handled =
                    exceptionResolver.resolveException(request, response, null, new RequestBodyTooLargeException());
            if (handled == null) {
                response.sendError(HttpStatus.CONTENT_TOO_LARGE.value());
            }
            return;
        }
        chain.doFilter(new LimitedRequest(request, limit), response);
    }

    /** The limit of the request's route: the general one unless a {@link RequestBodyLimit} names it. */
    private long limitOf(HttpServletRequest request) {
        PathContainer path = PathContainer.parsePath(request.getRequestURI());
        for (Route route : routes) {
            if (route.method().equals(request.getMethod()) && route.pattern().matches(path)) {
                return route.maxBytes();
            }
        }
        return maxBytes;
    }

    private record Route(String method, PathPattern pattern, long maxBytes) {}

    private static final class LimitedRequest extends HttpServletRequestWrapper {

        private final long maxBytes;
        private @Nullable ServletInputStream stream;

        LimitedRequest(HttpServletRequest request, long maxBytes) {
            super(request);
            this.maxBytes = maxBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (stream == null) {
                stream = new LimitedInputStream(super.getInputStream(), maxBytes);
            }
            return stream;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            Charset charset = encoding != null ? Charset.forName(encoding) : StandardCharsets.UTF_8;
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }

    private static final class LimitedInputStream extends ServletInputStream {

        private final ServletInputStream delegate;
        private final long maxBytes;
        private long count;

        LimitedInputStream(ServletInputStream delegate, long maxBytes) {
            this.delegate = delegate;
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int value = delegate.read();
            if (value >= 0) {
                count(1);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = delegate.read(buffer, offset, length);
            if (read > 0) {
                count(read);
            }
            return read;
        }

        private void count(int bytes) {
            count += bytes;
            if (count > maxBytes) {
                throw new RequestBodyTooLargeException();
            }
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            delegate.setReadListener(listener);
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
