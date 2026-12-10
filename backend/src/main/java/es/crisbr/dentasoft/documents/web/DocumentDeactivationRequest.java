package es.crisbr.dentasoft.documents.web;

import es.crisbr.dentasoft.documents.DocumentDeletionReason;
import jakarta.validation.constraints.NotNull;

/**
 * Why a document is deactivated.
 *
 * @param reason one of a closed list: there is no free text, which could hold clinical data
 */
record DocumentDeactivationRequest(@NotNull DocumentDeletionReason reason) {}
