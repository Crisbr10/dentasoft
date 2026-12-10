package app.dentasoft.documents.web;

import app.dentasoft.documents.DocumentDeletionReason;
import jakarta.validation.constraints.NotNull;

/**
 * Why a document is deactivated.
 *
 * @param reason one of a closed list: there is no free text, which could hold clinical data
 */
record DocumentDeactivationRequest(@NotNull DocumentDeletionReason reason) {}
