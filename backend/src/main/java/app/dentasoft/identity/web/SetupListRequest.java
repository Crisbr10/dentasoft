package app.dentasoft.identity.web;

import jakarta.validation.constraints.NotNull;

/** Whether the user hides the list «Pon en marcha tu clínica» of the home page in the active clinic. */
public record SetupListRequest(@NotNull Boolean hidden) {}
