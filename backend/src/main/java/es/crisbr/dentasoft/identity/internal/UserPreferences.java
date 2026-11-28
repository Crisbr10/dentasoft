package es.crisbr.dentasoft.identity.internal;

import es.crisbr.dentasoft.identity.ActivePractitioners;
import es.crisbr.dentasoft.identity.AgendaView;
import es.crisbr.dentasoft.identity.InterfaceLanguage;
import es.crisbr.dentasoft.identity.PractitionerSummary;
import es.crisbr.dentasoft.identity.persistence.PractitionerRole;
import es.crisbr.dentasoft.identity.persistence.PractitionerRoleRepository;
import es.crisbr.dentasoft.identity.persistence.UserClinicPreference;
import es.crisbr.dentasoft.identity.persistence.UserClinicPreferenceRepository;
import es.crisbr.dentasoft.shared.CurrentUser;
import es.crisbr.dentasoft.tenancy.ActiveLocations;
import es.crisbr.dentasoft.tenancy.ClinicDirectory;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The signed-in user's preferences in the active clinic (M02-T10): the agenda view, practitioner and treatment room
 * the agenda opens with, and the interface language, which is the user's in every clinic ({@link UserAccounts}).
 * Every member of the clinic has their own, and only reaches their own: Row Level Security hides everyone else's
 * (V015), also from {@code ADMIN_CLINICA}.
 *
 * <p>What the user did not choose comes from the clinic: its locale for the language, and for the agenda the day view
 * and the user's own practitioner record. A practitioner or room chosen before and deactivated since is ignored, not
 * an error: the choice is kept, and counts again if it is reactivated.
 */
@Service
public class UserPreferences {

    /** Any member of the active clinic: the roles exist only there (ADR 0015). */
    private static final String MEMBER =
            "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION', 'FACTURACION')";

    /** The agenda view when neither the user nor the clinic chose one: the clinic's own setting comes with M06. */
    static final AgendaView DEFAULT_AGENDA_VIEW = AgendaView.DAY;

    /** The interface language when the clinic's locale is none of the available ones. */
    static final InterfaceLanguage DEFAULT_LANGUAGE = InterfaceLanguage.ES;

    private final UserClinicPreferenceRepository preferences;
    private final PractitionerRoleRepository practitionerRecords;
    private final ActivePractitioners practitioners;
    private final ActiveLocations locations;
    private final UserAccounts accounts;
    private final ClinicDirectory clinics;

    UserPreferences(
            UserClinicPreferenceRepository preferences,
            PractitionerRoleRepository practitionerRecords,
            ActivePractitioners practitioners,
            ActiveLocations locations,
            UserAccounts accounts,
            ClinicDirectory clinics) {
        this.preferences = preferences;
        this.practitionerRecords = practitionerRecords;
        this.practitioners = practitioners;
        this.locations = locations;
        this.accounts = accounts;
        this.clinics = clinics;
    }

    /** The user's preferences in the active clinic: what they chose, and what applies. */
    @PreAuthorize(MEMBER)
    @Transactional(readOnly = true)
    public PreferencesDetails ofCurrentUser() {
        return details(preferences.findByUserId(currentUser()).orElse(null));
    }

    /**
     * Replaces the user's choices in the active clinic; a {@code null} goes back to the clinic's default. The
     * practitioner and room must be active ones of the clinic. The first save creates the row.
     *
     * @param version the version the client read, or {@code null} if it read none (nothing saved yet)
     * @throws es.crisbr.dentasoft.identity.PractitionerUnavailableException if the clinic has no active practitioner
     *     with {@code data.defaultPractitionerId()}
     * @throws es.crisbr.dentasoft.tenancy.LocationUnavailableException if the clinic has no active room with {@code
     *     data.defaultLocationId()}
     * @throws PreferencesVersionConflictException if they changed since the client read {@code version}
     */
    @PreAuthorize(MEMBER)
    @Transactional
    public PreferencesDetails update(PreferencesData data, @Nullable Long version) {
        UUID user = currentUser();
        Optional<UserClinicPreference> found = preferences.findByUserId(user);
        Long current = found.map(UserClinicPreference::getVersion).orElse(null);
        if (current == null ? version != null : !current.equals(version)) {
            throw new PreferencesVersionConflictException();
        }
        // Locked until the commit, so neither is deactivated between the check and the save.
        if (data.defaultPractitionerId() != null) {
            practitioners.requireActive(data.defaultPractitionerId());
        }
        if (data.defaultLocationId() != null) {
            locations.requireActive(data.defaultLocationId());
        }
        UserClinicPreference preference = found.orElseGet(() -> new UserClinicPreference(user));
        preference.setAgendaView(data.agendaView());
        preference.setDefaultPractitionerId(data.defaultPractitionerId());
        preference.setDefaultLocationId(data.defaultLocationId());
        preferences.save(preference);
        flush();
        return details(preference);
    }

    private PreferencesDetails details(@Nullable UserClinicPreference preference) {
        Choices chosen = preference == null
                ? new Choices(null, null, null)
                : new Choices(
                        preference.getAgendaView(),
                        preference.getDefaultPractitionerId(),
                        preference.getDefaultLocationId());
        InterfaceLanguage language = accounts.languageOfCurrentUser()
                .or(() -> clinics.locale(TenantContext.current()).flatMap(InterfaceLanguage::ofLocale))
                .orElse(DEFAULT_LANGUAGE);
        Effective effective = new Effective(
                language,
                chosen.agendaView() != null ? chosen.agendaView() : DEFAULT_AGENDA_VIEW,
                effectivePractitioner(chosen.defaultPractitionerId()),
                effectiveLocation(chosen.defaultLocationId()));
        return new PreferencesDetails(chosen, effective, preference == null ? null : preference.getVersion());
    }

    /** The chosen practitioner while active; otherwise the user's own record, if active; otherwise none. */
    private @Nullable UUID effectivePractitioner(@Nullable UUID chosen) {
        if (chosen != null) {
            PractitionerSummary summary =
                    practitioners.describe(List.of(chosen)).get(chosen);
            if (summary != null && summary.active()) {
                return chosen;
            }
        }
        return practitionerRecords
                .findByUserId(currentUser())
                .filter(PractitionerRole::isActive)
                .map(PractitionerRole::getId)
                .orElse(null);
    }

    /** The chosen room while active; otherwise none. */
    private @Nullable UUID effectiveLocation(@Nullable UUID chosen) {
        return chosen != null && locations.activeAmong(List.of(chosen)).contains(chosen) ? chosen : null;
    }

    /**
     * Writes now. Two first saves of the same user at once both find no row; the unique key stops the second, and a
     * concurrent change fails the version check: both are a 409 here instead of a 500 at commit.
     */
    private void flush() {
        try {
            preferences.flush();
        } catch (OptimisticLockingFailureException concurrentChange) {
            throw new PreferencesVersionConflictException();
        } catch (DataIntegrityViolationException violation) {
            if (UserClinicPreference.USER_KEY.equals(PractitionerRoles.violatedUniqueKey(violation))) {
                throw new PreferencesVersionConflictException();
            }
            throw violation;
        }
    }

    private static UUID currentUser() {
        return CurrentUser.id().orElseThrow(() -> new IllegalStateException("No signed-in user"));
    }

    /** What the user chooses in the active clinic; already validated by the web layer. */
    public record PreferencesData(
            @Nullable AgendaView agendaView,
            @Nullable UUID defaultPractitionerId,
            @Nullable UUID defaultLocationId) {}

    /** What the user chose: {@code null} where they did not. */
    public record Choices(
            @Nullable AgendaView agendaView,
            @Nullable UUID defaultPractitionerId,
            @Nullable UUID defaultLocationId) {}

    /**
     * What applies: the choice, or the clinic's default. {@code defaultPractitionerId} and {@code defaultLocationId}
     * are {@code null} when nothing applies, as when the chosen one was deactivated and there is no default.
     */
    public record Effective(
            InterfaceLanguage language,
            AgendaView agendaView,
            @Nullable UUID defaultPractitionerId,
            @Nullable UUID defaultLocationId) {}

    /**
     * The user's preferences as the API returns them.
     *
     * @param version what to send back with the next change; {@code null} while nothing was saved
     */
    public record PreferencesDetails(
            Choices chosen, Effective effective, @Nullable Long version) {}
}
