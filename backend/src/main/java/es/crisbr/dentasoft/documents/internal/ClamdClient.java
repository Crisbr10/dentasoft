package es.crisbr.dentasoft.documents.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sends content to {@code clamd} with {@code INSTREAM} over TCP and reads its verdict (M05-T02, ADR 0033): the
 * content in chunks, each one after its length in four bytes, and a chunk of length zero at the end
 * (docs.clamav.net, clamd protocol). Only an explicit {@code OK} is clean: anything that cannot be read as an answer
 * is {@link ClamdUnavailableException}.
 */
class ClamdClient {

    private static final byte[] COMMAND = "zINSTREAM\0".getBytes(StandardCharsets.US_ASCII);
    private static final int CHUNK = 64 * 1024;
    private static final int MAX_REPLY = 1024;
    private static final Pattern FOUND = Pattern.compile("^stream: (.+) FOUND$");
    private static final Pattern SIGNATURE = Pattern.compile("[A-Za-z0-9._:/+-]{1,200}");

    private final ClamavProperties properties;

    ClamdClient(ClamavProperties properties) {
        this.properties = properties;
    }

    /**
     * The verdict on {@code content}, read to its end.
     *
     * @throws ClamdUnavailableException if {@code clamd} cannot be reached, does not answer in time, or answers
     *     something that is not a verdict
     * @throws IOException if {@code content} cannot be read
     */
    ClamdVerdict scan(InputStream content) throws IOException {
        String reply;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(properties.host(), properties.port()), (int)
                    properties.connectTimeout().toMillis());
            socket.setSoTimeout((int) properties.readTimeout().toMillis());
            OutputStream out = socket.getOutputStream();
            out.write(COMMAND);
            send(content, out);
            out.flush();
            reply = readReply(socket.getInputStream());
        } catch (ContentReadException e) {
            throw e.getCause();
        } catch (IOException e) {
            throw new ClamdUnavailableException("clamd did not answer", e);
        }
        return verdict(reply);
    }

    private static void send(InputStream content, OutputStream out) throws IOException {
        byte[] buffer = new byte[CHUNK];
        while (true) {
            int read;
            try {
                read = content.readNBytes(buffer, 0, CHUNK);
            } catch (IOException e) {
                throw new ContentReadException(e);
            }
            if (read == 0) {
                break;
            }
            out.write(ByteBuffer.allocate(4).putInt(read).array());
            out.write(buffer, 0, read);
            if (read < CHUNK) {
                break;
            }
        }
        out.write(new byte[4]);
    }

    /** Up to the terminating {@code \0} of the {@code z} form. */
    private static String readReply(InputStream in) throws IOException {
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        int value;
        while ((value = in.read()) > 0) {
            if (reply.size() == MAX_REPLY) {
                throw new ClamdUnavailableException("The answer of clamd is too long");
            }
            reply.write(value);
        }
        if (value < 0) {
            throw new ClamdUnavailableException("clamd closed the connection before answering");
        }
        return reply.toString(StandardCharsets.US_ASCII).strip();
    }

    static ClamdVerdict verdict(String reply) throws ClamdUnavailableException {
        if (reply.equals("stream: OK")) {
            return new ClamdVerdict.Clean();
        }
        Matcher found = FOUND.matcher(reply);
        if (found.matches()) {
            String signature = found.group(1);
            return new ClamdVerdict.Found(SIGNATURE.matcher(signature).matches() ? signature : "UNREADABLE");
        }
        if (reply.equals("INSTREAM size limit exceeded. ERROR")) {
            return new ClamdVerdict.TooLarge();
        }
        // Any other error (out of memory, reloading) may pass: the document is tried again.
        throw new ClamdUnavailableException("clamd answered something that is not a verdict");
    }

    /** The content could not be read: not a problem of clamd. */
    private static final class ContentReadException extends IOException {
        ContentReadException(IOException cause) {
            super(cause);
        }

        @Override
        public synchronized IOException getCause() {
            return (IOException) super.getCause();
        }
    }
}
