package app.dentasoft.patients.web;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * The patients an {@code ADMIN_CLINICA} confirms to block, from the list of those whose retention period has expired
 * (M04-T08): all of them are blocked, or none.
 */
public record PatientBlockRequest(@NotEmpty @Size(max = 100) List<@NotNull UUID> patientIds) {}
