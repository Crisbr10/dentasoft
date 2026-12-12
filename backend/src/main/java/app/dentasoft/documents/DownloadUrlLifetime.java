package app.dentasoft.documents;

/**
 * How long a download URL works (M05-T05). A closed list: the client never chooses a duration of its own.
 *
 * <p>The longest one is only for the viewer ({@link DownloadDisposition#INLINE}): the browser's PDF viewer may read a
 * large PDF in parts, with Range requests on the same URL, for as long as it is open. A file to save is downloaded at
 * once, so it never needs it.
 */
public enum DownloadUrlLifetime {
    /** The configured one ({@code DENTASOFT_S3_DOWNLOAD_URL_TTL}), 2 minutes by default. */
    DEFAULT,
    /** The longest a download URL may work, 5 minutes, whatever the configured one. */
    MAXIMUM
}
