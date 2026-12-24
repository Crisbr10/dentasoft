package app.dentasoft.identity;

import static app.dentasoft.identity.SectionAccess.EDIT;
import static app.dentasoft.identity.SectionAccess.VIEW;

import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The sections of the configuration area and who sees each one (M02-T09): the matrix of {@code
 * docs/plan/configuracion.md} («Secciones y permisos»), in its order, which is the order of the menu. Only the
 * sections that exist are listed; the task that builds a new section adds its row here and in {@code
 * ConfigurationSectionTests}.
 *
 * <p>This is what the frontend shows, not access control: every endpoint behind a section checks the role itself with
 * {@code @PreAuthorize}. Each section's data is audited by its own entities ({@code @AuditedEntity}).
 */
public enum ConfigurationSection {
    /** Clinic data, opening hours, time zone and treatment rooms (M01-T06, M01-T10). */
    CLINIC(Map.of(
            ClinicRole.ADMIN_CLINICA, EDIT,
            ClinicRole.ODONTOLOGO, VIEW,
            ClinicRole.HIGIENISTA, VIEW,
            ClinicRole.RECEPCION, VIEW,
            ClinicRole.FACTURACION, VIEW)),
    /** Inviting users, changing their role and deactivating them (M02-T05, M02-T08). */
    USERS_AND_ROLES(Map.of(ClinicRole.ADMIN_CLINICA, EDIT)),
    /** Practitioner records (M02-T06, M02-T08). */
    PRACTITIONERS(Map.of(
            ClinicRole.ADMIN_CLINICA, EDIT,
            ClinicRole.ODONTOLOGO, VIEW,
            ClinicRole.HIGIENISTA, VIEW,
            ClinicRole.RECEPCION, VIEW,
            ClinicRole.FACTURACION, VIEW)),
    /**
     * The practitioners' weekly schedules and the blocks (M06-T07), for the roles that work with the agenda. Each edits
     * a part: the administrator, everything; reception, the blocks; a dentist or hygienist, their own schedule and
     * blocks (ADR 0040).
     */
    AGENDA(Map.of(
            ClinicRole.ADMIN_CLINICA, EDIT,
            ClinicRole.ODONTOLOGO, EDIT,
            ClinicRole.HIGIENISTA, EDIT,
            ClinicRole.RECEPCION, EDIT)),
    /**
     * The clinic's legal texts for consents, the consent purposes it offers, its retention period and the export of a
     * patient's data (M04-T07).
     */
    PRIVACY_AND_GDPR(Map.of(ClinicRole.ADMIN_CLINICA, EDIT)),
    /** The clinic's audit log, consulted and exported (M01-T09); active sessions are still to come. */
    SECURITY_AND_AUDIT(Map.of(ClinicRole.ADMIN_CLINICA, EDIT)),
    /**
     * Each user's own preferences in the clinic, and a practitioner's own calendar colour (M02-T10). Not for {@code
     * PLATFORM_ADMIN} yet: the preferences belong to a clinic, and the language alone is not worth a section.
     */
    PREFERENCES(Map.of(
            ClinicRole.ADMIN_CLINICA, EDIT,
            ClinicRole.ODONTOLOGO, EDIT,
            ClinicRole.HIGIENISTA, EDIT,
            ClinicRole.RECEPCION, EDIT,
            ClinicRole.FACTURACION, EDIT)),
    /** Clinic administration of the platform (M01-T05, M02-T08, M02-T11): only {@code PLATFORM_ADMIN}. */
    PLATFORM(Map.of(), EDIT);

    /**
     * A section the user sees, and what they may do in it.
     *
     * @param section the section
     * @param access whether they edit it or only see it
     */
    public record VisibleSection(ConfigurationSection section, SectionAccess access) {}

    private final Map<ClinicRole, SectionAccess> clinicAccess;
    private final @Nullable SectionAccess platformAccess;

    ConfigurationSection(Map<ClinicRole, SectionAccess> clinicAccess) {
        this(clinicAccess, null);
    }

    ConfigurationSection(Map<ClinicRole, SectionAccess> clinicAccess, @Nullable SectionAccess platformAccess) {
        this.clinicAccess = clinicAccess.isEmpty() ? Map.of() : new EnumMap<>(clinicAccess);
        this.platformAccess = platformAccess;
    }

    /** The sections a member of a clinic with {@code role} sees there, in menu order. */
    public static List<VisibleSection> visibleTo(ClinicRole role) {
        return visibleTo(Set.of(role));
    }

    /**
     * The sections a member of a clinic with {@code roles} sees there, in menu order: every section one of the roles
     * sees, which they edit if one of the roles edits it (M02-T13).
     */
    public static List<VisibleSection> visibleTo(Set<ClinicRole> roles) {
        return Arrays.stream(values())
                .flatMap(section -> roles.stream()
                        .map(section.clinicAccess::get)
                        .filter(Objects::nonNull)
                        .min(Comparator.naturalOrder())
                        .stream()
                        .map(access -> new VisibleSection(section, access)))
                .toList();
    }

    /**
     * The sections of {@code PLATFORM_ADMIN}, a realm role with no clinic. A platform administrator never sees a
     * clinic's sections: to work in one they use another account (ADR 0016).
     */
    public static List<VisibleSection> visibleToPlatformAdmin() {
        return Arrays.stream(values())
                .flatMap(section -> Optional.ofNullable(section.platformAccess).stream()
                        .map(access -> new VisibleSection(section, access)))
                .toList();
    }
}
