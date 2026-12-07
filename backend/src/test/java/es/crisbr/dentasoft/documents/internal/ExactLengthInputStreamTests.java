package es.crisbr.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class ExactLengthInputStreamTests {

    private static final byte[] CONTENT = "sample content".getBytes(StandardCharsets.US_ASCII);

    @Test
    void passesExactlyTheDeclaredBytesAndTheirDigest() throws Exception {
        MessageDigest digest = sha256();
        ExactLengthInputStream exact = exact(CONTENT, CONTENT.length, digest);

        assertThat(exact.readAllBytes()).isEqualTo(CONTENT);
        assertThat(exact.complete()).isTrue();
        assertThat(HexFormat.of().formatHex(digest.digest()))
                .isEqualTo(HexFormat.of().formatHex(sha256().digest(CONTENT)));
    }

    @Test
    void failsWhenTheContentEndsBeforeItsDeclaredSize() {
        ExactLengthInputStream exact = exact(CONTENT, CONTENT.length + 1L, sha256());

        assertThatThrownBy(exact::readAllBytes).isInstanceOf(IOException.class).hasMessageContaining("shorter");
        assertThat(exact.complete()).isFalse();
    }

    @Test
    void failsWhenTheContentGoesOnAfterItsDeclaredSize() {
        ExactLengthInputStream exact = exact(CONTENT, CONTENT.length - 1L, sha256());

        assertThatThrownBy(exact::readAllBytes).isInstanceOf(IOException.class).hasMessageContaining("longer");
        assertThat(exact.complete()).isFalse();
    }

    @Test
    void aFailureIsFinal() {
        ExactLengthInputStream exact = exact(CONTENT, CONTENT.length + 1L, sha256());
        assertThatThrownBy(exact::readAllBytes).isInstanceOf(IOException.class);

        assertThatThrownBy(exact::read).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> exact.read(new byte[4], 0, 4)).isInstanceOf(IOException.class);
        assertThat(exact.complete()).isFalse();
    }

    @Test
    void neverSkipsNorRewinds() throws Exception {
        ExactLengthInputStream exact = exact(CONTENT, CONTENT.length, sha256());
        exact.mark(CONTENT.length);

        assertThat(exact.markSupported()).isFalse();
        assertThatThrownBy(() -> exact.skip(1)).isInstanceOf(IOException.class);
        assertThatThrownBy(exact::reset).isInstanceOf(IOException.class);
        assertThat(exact.readAllBytes()).isEqualTo(CONTENT);
    }

    @Test
    void isNotCompleteUntilEveryByteWasRead() throws Exception {
        ExactLengthInputStream exact = exact(CONTENT, CONTENT.length, sha256());

        assertThat(exact.read(new byte[4], 0, 4)).isEqualTo(4);
        assertThat(exact.complete()).isFalse();
    }

    private static ExactLengthInputStream exact(byte[] content, long length, MessageDigest digest) {
        return new ExactLengthInputStream(new ByteArrayInputStream(content), length, digest);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
