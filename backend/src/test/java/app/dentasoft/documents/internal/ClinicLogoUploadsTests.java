package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import app.dentasoft.documents.internal.InvalidLogoUploadException.Problem;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** The body of a logo's upload is read whole, and an interrupted one is the client's error, never a 500 (M05-T06). */
class ClinicLogoUploadsTests {

    @Test
    void readsExactlyTheDeclaredLength() {
        byte[] body = {1, 2, 3, 4, 5};

        assertThat(ClinicLogoUploads.read(new ByteArrayInputStream(body), 5)).isEqualTo(body);
    }

    @Test
    void aBodyShorterThanDeclaredIsAnIncompleteUpload() {
        assertIncomplete(new ByteArrayInputStream(new byte[] {1, 2, 3}), 5);
    }

    @Test
    void aBodyThatFailsWhileReadIsAnIncompleteUpload() {
        InputStream failing = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("The client went away");
            }
        };

        assertIncomplete(failing, 5);
    }

    private static void assertIncomplete(InputStream body, int length) {
        assertThatExceptionOfType(InvalidLogoUploadException.class)
                .isThrownBy(() -> ClinicLogoUploads.read(body, length))
                .satisfies(error -> {
                    assertThat(error.problem()).isEqualTo(Problem.INCOMPLETE);
                    assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                });
    }
}
