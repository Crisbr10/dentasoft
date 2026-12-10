package es.crisbr.dentasoft.documents.internal;

import java.util.UUID;

/** A document was uploaded and its row committed: it can be scanned (M05-T02). Identifiers only. */
record DocumentUploaded(UUID clinicId, UUID documentId) {}
