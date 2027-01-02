package app.dentasoft;

import static app.dentasoft.GuidePermissions.Kind.DO;
import static app.dentasoft.GuidePermissions.Kind.SEE;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.GuidePermissions.Answer;
import app.dentasoft.GuidePermissions.Kind;
import app.dentasoft.GuidePermissions.Permission;
import app.dentasoft.GuidePermissions.Row;
import app.dentasoft.documents.DocumentCategory;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.patients.PatientStatusFilter;
import app.dentasoft.patients.internal.Patients.PatientSearch;
import app.dentasoft.scheduling.BlockReason;
import app.dentasoft.scheduling.BlockScope;
import app.dentasoft.scheduling.internal.AgendaAccessInGuide;
import app.dentasoft.scheduling.internal.AgendaBlocks.NewBlock;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.EvaluationContext;
import org.springframework.security.access.expression.ExpressionUtils;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.util.SimpleMethodInvocation;
import org.springframework.util.ClassUtils;

/**
 * «Permisos de cada rol», of the user guide, against every {@code @PreAuthorize} of the application, evaluated for each
 * role as Spring Security does. It fails if a permission changes and its row does not, and if a protected method is
 * neither behind a row ({@link #BEHIND_ROWS}) nor left out with a reason ({@link #LEFT_OUT}).
 *
 * <p>The rules that are inside a method are not in its annotation: {@link #ROLES_READ_INSIDE} says which ones there are
 * and what checks them. {@link #NOT_COMPARED} has what nothing here can compare.
 */
class GuidePermissionsTests {

    /** One permission of a row: a method, all its overloads, and the arguments its annotation looks at, if any. */
    private record Use(String row, Kind kind, String method, List<Object> arguments, boolean wholeClinic) {

        String name() {
            String with = arguments.isEmpty() ? "" : " con " + arguments;
            return "«" + method + "»" + with + (wholeClinic ? " (de toda la clínica)" : "");
        }

        @Override
        public String toString() {
            return row + ": " + name();
        }
    }

    private static final List<Use> BEHIND_ROWS = Stream.of(
                    // Agenda
                    see(
                            "Ver la agenda y las citas",
                            "Appointments.get",
                            "Appointments.markOf",
                            "Appointments.statusHistory",
                            "Appointments.list",
                            "Appointments.counts"),
                    does(
                            "Dar, mover y cancelar citas",
                            "Appointments.book",
                            "Appointments.move",
                            "Appointments.assignRoom",
                            "Appointments.changeStatus",
                            "SlotSearch.search"),
                    see(
                            "Ver los horarios, los festivos y los bloqueos",
                            "PractitionerSchedules.list",
                            "AgendaBlocks.list"),
                    does(
                            "Cambiar el horario semanal de un profesional",
                            "PractitionerSchedules.add",
                            "PractitionerSchedules.change",
                            "PractitionerSchedules.remove"),
                    doesWith("Bloquear días u horas de un profesional", "AgendaBlocks.create", BlockScope.PRACTITIONER),
                    does("Bloquear días u horas de un profesional", "AgendaBlocks.change", "AgendaBlocks.remove"),
                    doesWith(
                            "Bloquear un gabinete o toda la clínica, por ejemplo un festivo",
                            "AgendaBlocks.create",
                            BlockScope.ROOM),
                    doesWith(
                            "Bloquear un gabinete o toda la clínica, por ejemplo un festivo",
                            "AgendaBlocks.create",
                            BlockScope.CLINIC),
                    ofWholeClinic(
                            "Bloquear un gabinete o toda la clínica, por ejemplo un festivo",
                            "AgendaBlocks.change",
                            "AgendaBlocks.remove"),
                    // Pacientes
                    see("Buscar pacientes y ver sus datos", "Patients.get"),
                    seesWith("Buscar pacientes y ver sus datos", "Patients.search", PatientStatusFilter.ACTIVE),
                    does(
                            "Dar de alta pacientes y corregir sus datos",
                            "Patients.create",
                            "Patients.update",
                            "Patients.duplicates"),
                    does(
                            "Ver y cambiar los antecedentes y las alergias",
                            "ClinicalRecords.getClinical",
                            "ClinicalRecords.getHistory",
                            "ClinicalRecords.forPatient",
                            "ClinicalRecords.saveMedicalHistory",
                            "ClinicalRecords.confirmNoKnownAllergies",
                            "ClinicalRecords.addAllergy",
                            "ClinicalRecords.updateAllergy",
                            "ClinicalRecords.withdrawAllergy"),
                    does(
                            "Ver los consentimientos y retirarlos",
                            "Consents.getConsents",
                            "Consents.getHistory",
                            "Consents.revoke"),
                    does("Anotar un consentimiento nuevo", "Consents.grant", "Consents.listTexts"),
                    does("Dar de baja a un paciente", "Patients.deactivate", "Patients.pendingAppointments"),
                    does("Ver los pacientes de baja y reactivarlos", "Patients.reactivate"),
                    doesWith(
                            "Ver los pacientes de baja y reactivarlos",
                            "Patients.search",
                            PatientStatusFilter.DEACTIVATED),
                    doesWith("Ver los pacientes de baja y reactivarlos", "Patients.search", PatientStatusFilter.ALL),
                    // Documentos de un paciente
                    see(
                            "Ver y descargar los administrativos",
                            "DocumentRecords.listOfPatient",
                            "DocumentDownloads.downloadUrl"),
                    uploads("Subir los administrativos", false),
                    uploads("Subir los clínicos", true),
                    does("Quitar los administrativos", "DocumentRecords.deactivate"),
                    // Protección de datos
                    does("Exportar los datos de un paciente", "PatientExports.export"),
                    does("Exportar los datos de un paciente bloqueado", "PatientExports.exportBlocked"),
                    does("Ver el plazo de conservación de un paciente", "PatientRetentions.get"),
                    does(
                            "Aplicar y levantar una retención legal",
                            "LegalHolds.list",
                            "LegalHolds.place",
                            "LegalHolds.release"),
                    does(
                            "Bloquear pacientes y destruir sus datos",
                            "PatientErasures.candidates",
                            "PatientErasures.block",
                            "PatientErasures.blocked",
                            "PatientErasures.destroy"),
                    does(
                            "Anular las citas de un paciente que ya está de baja",
                            "DeactivatedPatientsAppointments.count",
                            "DeactivatedPatientsAppointments.list",
                            "DeactivatedPatientsAppointments.cancel"),
                    does(
                            "Publicar los textos legales y elegir las finalidades",
                            "Consents.publishText",
                            "ConsentPurposes.list",
                            "ConsentPurposes.choose"),
                    // Configuración
                    see(
                            "Datos, horario, gabinetes y logo de la clínica",
                            "ClinicConfiguration.clinic",
                            "ClinicConfiguration.settings",
                            "ClinicOpeningHours.week",
                            "Locations.list",
                            "Locations.get",
                            "ClinicLogoRecords.state",
                            "ClinicLogoRecords.downloadUrl"),
                    does(
                            "Datos, horario, gabinetes y logo de la clínica",
                            "ClinicConfiguration.updateClinic",
                            "ClinicConfiguration.updateSettings",
                            "ClinicConfiguration.resetRetention",
                            "ClinicOpeningHours.replaceWeek",
                            "Locations.create",
                            "Locations.update",
                            "Locations.deactivate",
                            "Locations.activate",
                            "ClinicLogoUploads.upload",
                            "ClinicLogoUploads.remove"),
                    does(
                            "Invitar a personas y cambiar sus roles",
                            "ClinicUsers.list",
                            "ClinicUsers.invite",
                            "ClinicUsers.resendInvitation",
                            "ClinicUsers.changeRoles",
                            "ClinicUsers.deactivate",
                            "ClinicMemberships.list",
                            "ClinicMemberships.get",
                            "ClinicMemberships.addOrReactivate",
                            "ClinicMemberships.changeRoles",
                            "ClinicMemberships.deactivate"),
                    see("Fichas de los profesionales", "PractitionerRoles.list", "PractitionerRoles.get"),
                    does(
                            "Fichas de los profesionales",
                            "PractitionerRoles.create",
                            "PractitionerRoles.update",
                            "PractitionerRoles.deactivate",
                            "PractitionerRoles.activate"),
                    does(
                            "Registro de auditoría",
                            "AuditLogEntries.list",
                            "AuditLogEntries.export",
                            "AuditLogEntries.profilesOf"),
                    does("Tus preferencias", "UserPreferences.ofCurrentUser", "UserPreferences.update"),
                    does(
                            "Tu propio color en la agenda",
                            "PractitionerRoles.ownAgendaColor",
                            "PractitionerRoles.changeOwnAgendaColor"))
            .flatMap(uses -> uses)
            .toList();

    private static final String OWN_ACCOUNT = "what anyone signed in does with their own account, without any role";
    private static final String PLATFORM = "the platform's administration, which has no role in the clinic";
    private static final String OTHER_MODULES = "other modules ask it for what they show: it is behind no screen";

    private static final String SETUP_LIST =
            "the list of the home page that says what the clinic still needs: each screen it opens has its own row";

    /** Protected methods no row talks about, and why. A whole class, or one method. */
    private static final Map<String, String> LEFT_OUT = Map.ofEntries(
            entry("ActiveClinicAccess", OWN_ACCOUNT),
            entry("ClinicDirectory", OWN_ACCOUNT),
            entry("InvitationAcceptance", OWN_ACCOUNT),
            entry("MyClinics", OWN_ACCOUNT),
            entry("UserAccounts", OWN_ACCOUNT),
            entry("ClinicAdministration", PLATFORM),
            entry("FirstAdminInvitations", PLATFORM),
            entry("FirstAdminMemberships", PLATFORM),
            entry("PlatformFirstAdminInvitees", PLATFORM),
            entry("ConfigurationSections.ofPlatformAdmin", PLATFORM),
            entry("ConfigurationSections.ofActiveClinic", "the menu of the configuration, which is not a permission"),
            entry("ClinicAgendaSettingsReader", OTHER_MODULES),
            entry("ClinicRetentionSettings", OTHER_MODULES),
            entry("ClinicLogoRecords.cleanLogo", OTHER_MODULES),
            entry("Locations.requireActive", OTHER_MODULES),
            entry("Locations.activeAmong", OTHER_MODULES),
            entry("PractitionerRoles.requireActive", OTHER_MODULES),
            entry("PractitionerRoles.describe", OTHER_MODULES),
            entry("PractitionerRoles.ownId", OTHER_MODULES),
            entry("PractitionerRoles.anyActiveAmong", OTHER_MODULES),
            entry("ClinicSetup", SETUP_LIST),
            entry("OpeningHoursSetupCheck", SETUP_LIST),
            entry("RoomsSetupCheck", SETUP_LIST),
            entry("TeamSetupCheck", SETUP_LIST),
            entry("PractitionersSetupCheck", SETUP_LIST),
            entry("SchedulesSetupCheck", SETUP_LIST),
            entry("UserPreferences.hideSetup", SETUP_LIST),
            entry("DocumentRecords.quarantine", "no screen shows the documents in quarantine, so the guide cannot"));

    /** The files that look at the user's roles inside a method, how many times, and what checks that rule. */
    private static final Map<String, String> ROLES_READ_INSIDE = new TreeMap<>(Map.of(
            "ActiveClinicFilter.java ×1", "it gives the roles: it decides nothing",
            "ConfigurationSections.java ×1", "the menu: ConfigurationSectionsApiTests",
            "DocumentRecords.java ×3", "DocumentPermissionsInGuideTests",
            "DocumentDownloads.java ×1", "DocumentPermissionsInGuideTests",
            "Patients.java ×5", "PatientPermissionsInGuideTests",
            "PatientNamesService.java ×1", "PatientPermissionsInGuideTests"));

    /**
     * What the page says that no test compares with the backend, and why. Whoever changes one of these has to read the
     * page again.
     */
    private static final Map<String, String> NOT_COMPARED = Map.of(
            "«Nadie cambia sus propios roles»",
            "it depends on who the other person is, not on a role: ClinicUsersMembershipTests has the rule",
            "«hace falta, además del rol, tener ficha de profesional»",
            "it depends on a stored record, not on a role: OwnAgendaColorApiTests has the rule",
            "An administrator may remove a clinical document that is in quarantine",
            "the page does not say it, as no screen shows the quarantine: DocumentRecordsApiTests has the rule",
            "The sentences around the tables",
            "they are text: only the cells are compared");

    private static final Pattern READS_ROLES =
            Pattern.compile("getAuthorities\\(\\)|hasClinicalRole\\(\\)|isClinicAdmin\\(\\)");

    private static final Map<String, List<Method>> PROTECTED = protectedMethods();

    static List<Use> uses() {
        return BEHIND_ROWS;
    }

    @ParameterizedTest
    @MethodSource("uses")
    void theGuideSaysWhatTheBackendAllows(Use use) {
        List<Method> methods = PROTECTED.get(use.method());
        assertThat(methods)
                .as("«%s», de la fila «%s», ya no existe o no tiene @PreAuthorize", use.method(), use.row())
                .isNotNull();
        for (Method method : methods) {
            GuidePermissions.assertSaysTheSame(use.row(), use.kind(), use.name(), permission(method, use));
        }
    }

    @Test
    void everyProtectedMethodIsBehindARowOrLeftOutWithAReason() {
        Set<String> behindRows = BEHIND_ROWS.stream().map(Use::method).collect(Collectors.toSet());
        Set<String> unknown = PROTECTED.keySet().stream()
                .filter(method -> !behindRows.contains(method) && !isLeftOut(method))
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(unknown)
                .as("Métodos con @PreAuthorize que la guía no tiene en cuenta. Añade cada uno a la fila que toque de"
                        + " docs/guia/permisos-de-cada-rol.md, en BEHIND_ROWS, o a LEFT_OUT con el motivo")
                .isEmpty();
        assertThat(behindRows).as("in a row and left out at once").noneMatch(GuidePermissionsTests::isLeftOut);
    }

    @Test
    void nothingIsLeftOutThatNoLongerExists() {
        assertThat(LEFT_OUT.keySet())
                .allMatch(name -> PROTECTED.keySet().stream()
                        .anyMatch(method -> method.equals(name) || method.startsWith(name + ".")));
    }

    /** «Quitar los clínicos» and «Ver y descargar los clínicos» are only rules inside methods. */
    @Test
    void everyRowIsCompared() {
        Set<String> compared = BEHIND_ROWS.stream().map(Use::row).collect(Collectors.toCollection(TreeSet::new));
        compared.addAll(List.of("Ver y descargar los clínicos", "Quitar los clínicos"));

        List<String> written = GuidePermissions.rows().stream().map(Row::title).toList();
        assertThat(written).as("filas de la guía que nada compara").doesNotHaveDuplicates();
        assertThat(new TreeSet<>(written)).isEqualTo(compared);
    }

    /** «Solo ver» says two things, so both have to be compared. */
    @Test
    void aRowThatSaysSeeOnlyHasPermissionsOfBothKinds() {
        for (Row row : GuidePermissions.rows()) {
            if (row.answers().containsValue(Answer.SEE_ONLY)) {
                assertThat(BEHIND_ROWS.stream()
                                .filter(use -> use.row().equals(row.title()))
                                .map(Use::kind))
                        .as(row.title())
                        .contains(SEE, DO);
            }
        }
    }

    /** A new rule inside a method has to have its own case, as no annotation shows it. */
    @Test
    void everyRuleInsideAMethodIsKnown() throws IOException {
        Set<String> found = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                long times =
                        READS_ROLES.matcher(Files.readString(file)).results().count();
                if (times > 0) {
                    found.add(file.getFileName() + " ×" + times);
                }
            }
        }
        assertThat(found)
                .as("Código que mira los roles dentro de un método. Si la regla es nueva, añade su caso con"
                        + " GuidePermissions.assertSaysTheSame y cuéntala en ROLES_READ_INSIDE")
                .isEqualTo(ROLES_READ_INSIDE.keySet());
    }

    @Test
    void theSentencesNotComparedAreStillOnThePage() {
        String page = GuidePermissions.text();
        assertThat(NOT_COMPARED.keySet())
                .filteredOn(what -> what.startsWith("«"))
                .isNotEmpty()
                .allSatisfy(quoted -> assertThat(page).contains(quoted.substring(1, quoted.length() - 1)));
    }

    /** The lists above say which test has each rule they leave out: one renamed or deleted leaves it without any. */
    @Test
    void theTestsNamedInTheListsExist() throws IOException {
        Set<String> tests;
        try (Stream<Path> files = Files.walk(Path.of("src/test/java"))) {
            tests = files.map(file -> file.getFileName().toString().replace(".java", ""))
                    .collect(Collectors.toSet());
        }
        List<String> named = Stream.concat(NOT_COMPARED.values().stream(), ROLES_READ_INSIDE.values().stream())
                .flatMap(why -> Pattern.compile("\\w+Tests\\b").matcher(why).results())
                .map(MatchResult::group)
                .toList();
        assertThat(named).isNotEmpty().allSatisfy(test -> assertThat(tests).contains(test));
    }

    /** The message is what whoever breaks a permission reads: what changed, in which row and on which page. */
    @Test
    void aDifferenceNamesThePermissionTheRowAndThePage() {
        Row row = GuidePermissions.row("Dar de baja a un paciente");
        Permission everyoneButBilling = (roles, own) -> !roles.equals(Set.of(ClinicRole.FACTURACION));

        assertThat(GuidePermissions.differences(row, DO, "«Patients.deactivate»", everyoneButBilling))
                .hasSize(2)
                .first()
                .asString()
                .contains(
                        "Ha cambiado el permiso «Patients.deactivate».",
                        "Odontología: el backend dice «Sí» y la guía dice «No».",
                        "Fila «Dar de baja a un paciente», de la tabla «Pacientes».",
                        "Página docs/guia/permisos-de-cada-rol.md, línea " + row.line() + ".");
    }

    private static boolean isLeftOut(String method) {
        return LEFT_OUT.containsKey(method) || LEFT_OUT.containsKey(method.substring(0, method.indexOf('.')));
    }

    private static Stream<Use> see(String row, String... methods) {
        return uses(row, SEE, false, methods);
    }

    private static Stream<Use> does(String row, String... methods) {
        return uses(row, DO, false, methods);
    }

    private static Stream<Use> ofWholeClinic(String row, String... methods) {
        return uses(row, DO, true, methods);
    }

    private static Stream<Use> uses(String row, Kind kind, boolean wholeClinic, String... methods) {
        return Arrays.stream(methods).map(method -> new Use(row, kind, method, List.of(), wholeClinic));
    }

    private static Stream<Use> seesWith(String row, String method, Object argument) {
        return Stream.of(new Use(row, SEE, method, List.of(argument), false));
    }

    private static Stream<Use> doesWith(String row, String method, Object argument) {
        return Stream.of(new Use(row, DO, method, List.of(argument), false));
    }

    private static Stream<Use> uploads(String row, boolean clinical) {
        return Arrays.stream(DocumentCategory.values())
                .filter(category -> category.isClinical() == clinical)
                .flatMap(category -> doesWith(row, "DocumentUploads.upload", category));
    }

    /** Every method with {@code @PreAuthorize}, its own or its class's, by «Class.method». */
    private static Map<String, List<Method>> protectedMethods() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        String annotation = PreAuthorize.class.getName();
        scanner.addIncludeFilter(
                (reader, factory) -> reader.getAnnotationMetadata().hasAnnotation(annotation)
                        || reader.getAnnotationMetadata().hasAnnotatedMethods(annotation));
        return scanner.findCandidateComponents("app.dentasoft").stream()
                .map(found -> ClassUtils.resolveClassName(String.valueOf(found.getBeanClassName()), null))
                // The endpoints and services the other tests declare are no part of the application.
                .filter(type -> type.getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .getPath()
                        .endsWith("/classes/"))
                .flatMap(type -> Arrays.stream(type.getDeclaredMethods()))
                .filter(method -> !method.isSynthetic()
                        && !Modifier.isStatic(method.getModifiers())
                        && !Modifier.isPrivate(method.getModifiers())
                        && preAuthorize(method) != null)
                .collect(Collectors.groupingBy(
                        method -> method.getDeclaringClass().getSimpleName() + "." + method.getName(),
                        TreeMap::new,
                        Collectors.toList()));
    }

    private static Permission permission(Method method, Use use) {
        PreAuthorize annotation = preAuthorize(method);
        assertThat(annotation).as(use.name()).isNotNull();
        return (roles, own) -> {
            UUID owner = own ? AgendaAccessInGuide.MINE : AgendaAccessInGuide.SOMEONE_ELSE;
            StaticApplicationContext beans = new StaticApplicationContext();
            beans.getBeanFactory().registerSingleton("agendaAccess", AgendaAccessInGuide.of(owner, use.wholeClinic()));
            DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
            handler.setApplicationContext(beans);
            Authentication user = UsernamePasswordAuthenticationToken.authenticated(
                    "user",
                    null,
                    AuthorityUtils.createAuthorityList(
                            roles.stream().map(role -> "ROLE_" + role.name()).toList()));
            EvaluationContext context = handler.createEvaluationContext(
                    () -> user, new SimpleMethodInvocation(null, method, arguments(method, use, owner)));
            return ExpressionUtils.evaluateAsBoolean(
                    handler.getExpressionParser().parseExpression(annotation.value()), context);
        };
    }

    /** Those the annotations look at; the rest are null, so one that starts to matter fails instead of passing. */
    private static @Nullable Object[] arguments(Method method, Use use, UUID owner) {
        List<@Nullable Object> values = new ArrayList<>();
        for (Class<?> type : method.getParameterTypes()) {
            values.add(argument(type, use.arguments(), owner));
        }
        return values.toArray();
    }

    private static @Nullable Object argument(Class<?> type, List<Object> given, UUID owner) {
        if (type == UUID.class) {
            return owner;
        }
        for (Object value : given) {
            if (type.isInstance(value)) {
                return value;
            }
            if (type == PatientSearch.class && value instanceof PatientStatusFilter status) {
                return new PatientSearch(null, null, null, null, status);
            }
            if (type == NewBlock.class && value instanceof BlockScope scope) {
                Instant start = Instant.parse("2030-01-07T09:00:00Z");
                return new NewBlock(scope, owner, null, BlockReason.OTHER, start, start.plusSeconds(3600));
            }
        }
        return null;
    }

    /** The method's own annotation, or else its class's, as Spring Security looks for it. */
    private static @Nullable PreAuthorize preAuthorize(Method method) {
        PreAuthorize own = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
        return own != null
                ? own
                : AnnotatedElementUtils.findMergedAnnotation(method.getDeclaringClass(), PreAuthorize.class);
    }
}
