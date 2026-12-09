package es.crisbr.dentasoft.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.TestTokens;
import es.crisbr.dentasoft.WithTestEnvironment;
import es.crisbr.dentasoft.shared.RequestBodyLimit;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.util.unit.DataSize;

/** Against the real Tomcat, because MockMvc always knows the body length. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dentasoft.http.max-request-body-size=1KB")
@WithTestEnvironment
@Import({TestEndpoints.class, RequestSizeTests.LargeRoute.class})
class RequestSizeTests {

    private static final int LIMIT = 1024;
    private static final int LARGE_LIMIT = 4 * LIMIT;

    /** A route with a larger limit of its own, as the upload of documents declares (M05-T02). */
    @TestConfiguration(proxyBeanMethods = false)
    static class LargeRoute {
        @Bean
        RequestBodyLimit largeRoute() {
            return new RequestBodyLimit(HttpMethod.POST, "/api/v1/test/large/{id}", DataSize.ofBytes(LARGE_LIMIT));
        }
    }

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Test
    void bodyWithinTheLimitIsAccepted() throws Exception {
        HttpResponse<String> response = post(HttpRequest.BodyPublishers.ofString(jsonOfSize(LIMIT)));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void declaredContentLengthOverTheLimitIsRejectedWith413() throws Exception {
        HttpResponse<String> response = post(HttpRequest.BodyPublishers.ofString(jsonOfSize(LIMIT + 1)));

        assertIsProblem413(response);
    }

    @Test
    void chunkedBodyOverTheLimitIsRejectedWith413() throws Exception {
        byte[] body = jsonOfSize(LIMIT * 4).getBytes(StandardCharsets.UTF_8);

        // ofInputStream has no known length, so the client sends Transfer-Encoding: chunked.
        HttpResponse<String> response =
                post(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)));

        assertIsProblem413(response);
    }

    @Test
    void chunkedBodyWithinTheLimitIsAccepted() throws Exception {
        byte[] body = jsonOfSize(LIMIT / 2).getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response =
                post(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void aRouteWithItsOwnLimitAcceptsBodiesUpToIt() throws Exception {
        HttpResponse<String> response = send(
                "/api/v1/test/large/1",
                "application/octet-stream",
                HttpRequest.BodyPublishers.ofByteArray(new byte[LARGE_LIMIT]));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"bytes\":" + LARGE_LIMIT + "}");
    }

    @Test
    void aRouteWithItsOwnLimitRejectsBodiesOverIt() throws Exception {
        assertIsProblem413(send(
                "/api/v1/test/large/1",
                "application/octet-stream",
                HttpRequest.BodyPublishers.ofByteArray(new byte[LARGE_LIMIT + 1])));

        byte[] chunked = new byte[LARGE_LIMIT * 2];
        assertIsProblem413(send(
                "/api/v1/test/large/1",
                "application/octet-stream",
                HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(chunked))));
    }

    /** The larger limit is only for its route and method: everything else keeps the general one. */
    @Test
    void otherRoutesAndMethodsKeepTheGeneralLimit() throws Exception {
        assertIsProblem413(send(
                "/api/v1/test/echo", "application/json", HttpRequest.BodyPublishers.ofString(jsonOfSize(LIMIT + 1))));

        HttpRequest put = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/test/large/1"))
                .header("Authorization", TestTokens.anyUser())
                .header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(new byte[LIMIT + 1]))
                .build();
        assertIsProblem413(client.send(put, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)));
    }

    /**
     * A multipart body is limited like any other: no endpoint takes multipart, and Spring's multipart support is off,
     * so nothing else would limit it.
     */
    @Test
    void multipartBodiesAreLimitedToo() throws Exception {
        assertIsProblem413(send(
                "/api/v1/test/echo",
                "multipart/form-data; boundary=x",
                HttpRequest.BodyPublishers.ofString("--x\r\n" + "y".repeat(LIMIT) + "\r\n--x--\r\n")));
    }

    private HttpResponse<String> send(String path, String contentType, HttpRequest.BodyPublisher body)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", TestTokens.anyUser())
                .header("Content-Type", contentType)
                .POST(body)
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void assertIsProblem413(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(response.body())
                .contains("\"status\":413")
                .contains("\"title\":\"Petición demasiado grande\"")
                .contains("\"detail\":\"El contenido de la petición supera el tamaño máximo permitido.\"");
    }

    private HttpResponse<String> post(HttpRequest.BodyPublisher body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/test/echo"))
                .header("Authorization", TestTokens.anyUser())
                .header("Content-Type", "application/json")
                .POST(body)
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** A JSON object of exactly {@code size} bytes. */
    private static String jsonOfSize(int size) {
        String prefix = "{\"text\":\"";
        String suffix = "\"}";
        return prefix + "x".repeat(size - prefix.length() - suffix.length()) + suffix;
    }
}
