package app.dentasoft.documents.internal;

import java.util.UUID;

/** A logo was uploaded and its row committed: it can be checked (M05-T06). Identifiers only. */
record LogoUploaded(UUID clinicId, UUID logoId) {}
