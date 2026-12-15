package app.dentasoft;

import java.nio.charset.StandardCharsets;

/**
 * The EICAR test file, harmless by design and recognized by every antivirus. Built when a test runs, from pieces that
 * are not EICAR on their own: written whole in a source file, the antivirus of the developer's machine would put the
 * file in quarantine.
 */
public final class TestEicar {

    private TestEicar() {}

    /** The EICAR file itself. */
    public static byte[] file() {
        String start = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$";
        String middle = "EICAR-STANDARD-ANTIVIRUS" + "-TEST-FILE!$";
        String end = "H+H*";
        return (start + middle + end).getBytes(StandardCharsets.US_ASCII);
    }

    /** A PDF with the EICAR file as one of its streams: a PDF by its content, infected for ClamAV. */
    public static byte[] insidePdf() {
        byte[] eicar = file();
        String head = "%PDF-1.7\n1 0 obj\n<< /Length " + eicar.length + " >>\nstream\n";
        String tail = "\nendstream\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n";
        byte[] pdf = new byte[head.length() + eicar.length + tail.length()];
        System.arraycopy(head.getBytes(StandardCharsets.US_ASCII), 0, pdf, 0, head.length());
        System.arraycopy(eicar, 0, pdf, head.length(), eicar.length);
        System.arraycopy(tail.getBytes(StandardCharsets.US_ASCII), 0, pdf, head.length() + eicar.length, tail.length());
        return pdf;
    }

    /** {@code image} with the EICAR file appended after its end: still a valid image, infected for ClamAV. */
    public static byte[] appendedTo(byte[] image) {
        byte[] eicar = file();
        byte[] infected = java.util.Arrays.copyOf(image, image.length + eicar.length);
        System.arraycopy(eicar, 0, infected, image.length, eicar.length);
        return infected;
    }
}
