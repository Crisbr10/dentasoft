package app.dentasoft.documents.internal;

import static app.dentasoft.documents.internal.PdfResources.BASE_URI;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Only resources of {@code templates/pdf/} and the logo of the request (M05-T04, ADR 0035). */
class PdfResourcesTests {

    private static final byte[] LOGO = {1, 2, 3};

    private final PdfResources resources = new PdfResources(getClass().getClassLoader(), LOGO);

    @Test
    void relativeUrisResolveInsideTheTemplateFolder() {
        assertThat(PdfResources.resolve(BASE_URI, "base.css")).isEqualTo(BASE_URI + "base.css");
        assertThat(PdfResources.resolve(BASE_URI, "./img/logo.png")).isEqualTo(BASE_URI + "img/logo.png");
        assertThat(PdfResources.resolve(BASE_URI, "img/../base.css")).isEqualTo(BASE_URI + "base.css");
        assertThat(PdfResources.resolve(BASE_URI + "css/main.css", "fonts.css")).isEqualTo(BASE_URI + "css/fonts.css");
        assertThat(PdfResources.resolve(BASE_URI + "css/main.css", "../base.css"))
                .isEqualTo(BASE_URI + "base.css");
        assertThat(PdfResources.resolve(BASE_URI, BASE_URI + "base.css")).isEqualTo(BASE_URI + "base.css");
        assertThat(PdfResources.resolve(null, BASE_URI)).isEqualTo(BASE_URI);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://evil.test/style.css",
                "https://evil.test/style.css",
                "HTTP://evil.test/style.css",
                "//evil.test/style.css",
                "file:/etc/passwd",
                "file:///etc/passwd",
                "file://evil.test/share/x.css",
                "C:\\Windows\\win.ini",
                "c:/Windows/win.ini",
                "\\\\evil.test\\share\\x.css",
                "/etc/passwd",
                "data:text/css,body{}",
                "data:image/png;base64,iVBORw0KGgo=",
                "jar:file:/app.jar!/x.css",
                "classpath:application.yml",
                "ftp://evil.test/x.css",
                "javascript:alert(1)",
                "../outside.css",
                "../../application.yml",
                "img/../../outside.css",
                "%2e%2e/outside.css",
                "..%2foutside.css",
                "a//b.css",
                "base.css?x=1",
                "base.css#x",
                "base .css",
                "",
                " ",
                "dentasoft-pdf:/../outside.css",
                "dentasoft-pdf://evil.test/x.css",
                "dentasoft-pdf:/a/../../outside.css"
            })
    void everyOtherUriIsRefused(String uri) {
        assertThat(PdfResources.resolve(BASE_URI, uri)).isNull();
        assertThat(resources.allowedAfterResolving(uri, null)).isFalse();
        assertThat(resources.open(uri).getStream()).isNull();
    }

    @Test
    void aBaseOutsideTheFolderResolvesNothing() {
        assertThat(PdfResources.resolve("http://evil.test/css/main.css", "x.css"))
                .isNull();
        assertThat(PdfResources.resolve("file:/etc/", "passwd")).isNull();
        assertThat(PdfResources.resolve(null, "base.css")).isNull();
    }

    @Test
    void urisOfAnotherSchemeDoNotEvenReachTheResolver() {
        assertThat(resources.allowedBeforeResolving("http://evil.test/x.css", null))
                .isFalse();
        assertThat(resources.allowedBeforeResolving("file:/etc/passwd", null)).isFalse();
        assertThat(resources.allowedBeforeResolving("data:text/css,body{}", null))
                .isFalse();
        assertThat(resources.allowedBeforeResolving("base.css", null)).isTrue();
        assertThat(resources.allowedBeforeResolving(BASE_URI + "base.css", null))
                .isTrue();
    }

    @Test
    void servesTheLogoOfTheRequestAndTheStyleOfTheFolder() throws IOException {
        try (InputStream logo = resources.open(BASE_URI + PdfResources.LOGO).getStream()) {
            assertThat(logo.readAllBytes()).containsExactly(LOGO);
        }
        try (InputStream css = resources.open(BASE_URI + "base.css").getStream()) {
            assertThat(new String(css.readAllBytes())).contains("Noto Sans");
        }
    }

    @Test
    void withoutLogoTheLogoUriServesNothingNorTheClasspath() {
        PdfResources withoutLogo = new PdfResources(getClass().getClassLoader(), null);

        assertThat(withoutLogo.open(BASE_URI + PdfResources.LOGO).getStream()).isNull();
    }

    @Test
    void templatesAndUnknownFilesAreNotServed() {
        assertThat(resources.open(BASE_URI + "example.html").getStream()).isNull();
        assertThat(resources.open(BASE_URI + "missing.css").getStream()).isNull();
        assertThat(resources.open(BASE_URI).getStream()).isNull();
    }

    @Test
    void refusedProtocolsServeNothing() {
        assertThat(PdfResources.refuse("http://evil.test/x.css").getStream()).isNull();
        assertThat(PdfResources.refuse("file:/etc/passwd").getReader()).isNull();
    }
}
