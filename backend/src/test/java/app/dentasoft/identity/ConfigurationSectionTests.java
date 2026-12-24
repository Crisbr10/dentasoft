package app.dentasoft.identity;

import static app.dentasoft.identity.ConfigurationSection.AGENDA;
import static app.dentasoft.identity.ConfigurationSection.CLINIC;
import static app.dentasoft.identity.ConfigurationSection.PLATFORM;
import static app.dentasoft.identity.ConfigurationSection.PRACTITIONERS;
import static app.dentasoft.identity.ConfigurationSection.PREFERENCES;
import static app.dentasoft.identity.ConfigurationSection.PRIVACY_AND_GDPR;
import static app.dentasoft.identity.ConfigurationSection.SECURITY_AND_AUDIT;
import static app.dentasoft.identity.ConfigurationSection.USERS_AND_ROLES;
import static app.dentasoft.identity.SectionAccess.EDIT;
import static app.dentasoft.identity.SectionAccess.VIEW;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.identity.ConfigurationSection.VisibleSection;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The matrix of {@code docs/plan/configuracion.md} («Secciones y permisos»), written out here row by row for the
 * sections that exist so far: a change to the catalog that does not match the document fails here.
 */
class ConfigurationSectionTests {

    static Stream<Arguments> matrix() {
        return Stream.of(
                Arguments.of(
                        ClinicRole.ADMIN_CLINICA,
                        List.of(
                                new VisibleSection(CLINIC, EDIT),
                                new VisibleSection(USERS_AND_ROLES, EDIT),
                                new VisibleSection(PRACTITIONERS, EDIT),
                                new VisibleSection(AGENDA, EDIT),
                                new VisibleSection(PRIVACY_AND_GDPR, EDIT),
                                new VisibleSection(SECURITY_AND_AUDIT, EDIT),
                                new VisibleSection(PREFERENCES, EDIT))),
                Arguments.of(
                        ClinicRole.ODONTOLOGO,
                        List.of(
                                new VisibleSection(CLINIC, VIEW),
                                new VisibleSection(PRACTITIONERS, VIEW),
                                new VisibleSection(AGENDA, EDIT),
                                new VisibleSection(PREFERENCES, EDIT))),
                Arguments.of(
                        ClinicRole.HIGIENISTA,
                        List.of(
                                new VisibleSection(CLINIC, VIEW),
                                new VisibleSection(PRACTITIONERS, VIEW),
                                new VisibleSection(AGENDA, EDIT),
                                new VisibleSection(PREFERENCES, EDIT))),
                Arguments.of(
                        ClinicRole.RECEPCION,
                        List.of(
                                new VisibleSection(CLINIC, VIEW),
                                new VisibleSection(PRACTITIONERS, VIEW),
                                new VisibleSection(AGENDA, EDIT),
                                new VisibleSection(PREFERENCES, EDIT))),
                Arguments.of(
                        ClinicRole.FACTURACION,
                        List.of(
                                new VisibleSection(CLINIC, VIEW),
                                new VisibleSection(PRACTITIONERS, VIEW),
                                new VisibleSection(PREFERENCES, EDIT))));
    }

    @ParameterizedTest
    @MethodSource("matrix")
    void eachClinicRoleSeesExactlyItsSectionsInMenuOrder(ClinicRole role, List<VisibleSection> expected) {
        assertThat(ConfigurationSection.visibleTo(role)).containsExactlyElementsOf(expected);
    }

    @Test
    void everyClinicRoleIsInTheMatrix() {
        assertThat(matrix().map(arguments -> arguments.get()[0]))
                .containsExactlyInAnyOrder((Object[]) ClinicRole.values());
    }

    /** Personal preferences are a clinic's (V015): a platform administrator, who has none, does not see them yet. */
    @Test
    void aPlatformAdministratorSeesOnlyThePlatform() {
        assertThat(ConfigurationSection.visibleToPlatformAdmin()).containsExactly(new VisibleSection(PLATFORM, EDIT));
    }
}
