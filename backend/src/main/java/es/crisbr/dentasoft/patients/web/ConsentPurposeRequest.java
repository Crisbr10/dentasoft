package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.ContactPurpose;
import jakarta.validation.constraints.NotNull;

/** Whether the clinic offers a consent purpose from now on (ADR 0031). */
public record ConsentPurposeRequest(
        @NotNull ContactPurpose purpose, @NotNull Boolean offered) {}
