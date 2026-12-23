package app.dentasoft.tenancy.web;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.TestData;
import app.dentasoft.tenancy.internal.ClinicConfigurationTestBase;
import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The clinic configuration API's own behaviour (status codes, validation, body), ready for when M02-T02 opens it. The
 * servlet filters, the security chain among them, are left out on purpose: {@link ClinicApiClosedTests} proves the
 * chain denies every request today. The services still check the role, and the active clinic is set as M02 will set
 * it: around the request.
 */
@AutoConfigureMockMvc(addFilters = false)
class ClinicConfigurationControllerTests extends ClinicConfigurationTestBase {

    private static final String CLINIC = "/api/v1/clinic";
    private static final String HOURS = CLINIC + "/hours-of-operation";
    private static final String LOCATIONS = CLINIC + "/locations";
    private static final String RETENTION_RESET = CLINIC + "/settings/retention-reset";

    @Autowired
    private MockMvcTester mvc;

    @Test
    void readsTheClinicWithEuropeMadridByDefault() {
        MvcTestResult result = asClinicA(() -> mvc.get().uri(CLINIC).exchange());

        assertThat(result).hasStatusOk().bodyJson().extractingPath("$.timezone").isEqualTo("Europe/Madrid");
        assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(CLINIC_A.toString());
    }

    @Test
    void updatesTheClinicAndRefusesAnOldVersion() {
        String change = "{\"name\":\" Clínica Prueba Renombrada \",\"timezone\":\"Atlantic/Canary\",\"version\":0}";

        assertThat(asClinicA(() -> send(mvc.put().uri(CLINIC), change)))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.name")
                .isEqualTo("Clínica Prueba Renombrada");
        assertThat(asClinicA(() -> send(mvc.put().uri(CLINIC), change)))
                .hasStatus(HttpStatus.CONFLICT)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Datos modificados por otra persona");
    }

    @Test
    void rejectsAnInvalidClinicNamingEveryField() {
        MvcTestResult result =
                asClinicA(() -> send(mvc.put().uri(CLINIC), "{\"name\":\"\",\"timezone\":\"Mars/Olympus\"}"));

        assertThat(result)
                .hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactlyInAnyOrder("name", "timezone", "version");
    }

    /** The legal name and tax id are not part of the request: sending them changes nothing. */
    @Test
    void ignoresTaxDataSentWithTheClinic() {
        asClinicA(() -> send(
                mvc.put().uri(CLINIC),
                "{\"name\":\"Clínica Prueba\",\"timezone\":\"Europe/Madrid\",\"version\":0,"
                        + "\"legalName\":\"Otra S.L.\",\"taxId\":\"B99999999\"}"));

        MvcTestResult result = asClinicA(() -> mvc.get().uri(CLINIC).exchange());
        assertThat(result).bodyJson().extractingPath("$.taxId").isEqualTo("B00000000");
        assertThat(result).bodyJson().extractingPath("$.legalName").isEqualTo(TestData.CLINIC_A.name() + " S.L.");
    }

    @Test
    void updatesTheSettingsAndRejectsInvalidOnes() {
        MvcTestResult updated = asClinicA(() -> send(
                mvc.put().uri(CLINIC + "/settings"),
                "{\"defaultAppointmentMinutes\":45,\"contactEmail\":\"\",\"contactPhone\":\"+34 600 000 000\","
                        + "\"version\":0}"));
        assertThat(updated)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.defaultAppointmentMinutes")
                .isEqualTo(45);
        assertThat(updated).bodyJson().extractingPath("$.contactEmail").isNull();
        assertThat(asClinicA(() -> send(
                        mvc.put().uri(CLINIC + "/settings"),
                        "{\"defaultAppointmentMinutes\":4,\"contactEmail\":\"no-es-un-email\","
                                + "\"contactPhone\":\"llámame\",\"version\":1}")))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactlyInAnyOrder("defaultAppointmentMinutes", "contactEmail", "contactPhone");
    }

    /** The grid of free slots: 15 minutes and an afternoon from 14:00 until the clinic changes them (V031, ADR 0040). */
    @Test
    void storesTheSearchSettingsAndKeepsThemWhenTheyAreMissing() {
        MvcTestResult initial =
                asClinicA(() -> mvc.get().uri(CLINIC + "/settings").exchange());
        assertThat(initial).bodyJson().extractingPath("$.slotStepMinutes").isEqualTo(15);
        assertThat(initial).bodyJson().extractingPath("$.afternoonStartsAt").isEqualTo("14:00:00");

        MvcTestResult changed = asClinicA(() -> send(
                mvc.put().uri(CLINIC + "/settings"),
                "{\"defaultAppointmentMinutes\":30,\"slotStepMinutes\":10,\"afternoonStartsAt\":\"15:30:45\","
                        + "\"version\":0}"));
        assertThat(changed)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.slotStepMinutes")
                .isEqualTo(10);
        // Whole minutes, as the opening hours.
        assertThat(changed).bodyJson().extractingPath("$.afternoonStartsAt").isEqualTo("15:30:00");

        MvcTestResult withoutThem = asClinicA(
                () -> send(mvc.put().uri(CLINIC + "/settings"), "{\"defaultAppointmentMinutes\":30,\"version\":1}"));
        assertThat(withoutThem)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.slotStepMinutes")
                .isEqualTo(10);
        assertThat(withoutThem).bodyJson().extractingPath("$.afternoonStartsAt").isEqualTo("15:30:00");
        assertThat(asClinicB(() -> mvc.get().uri(CLINIC + "/settings").exchange()))
                .bodyJson()
                .extractingPath("$.slotStepMinutes")
                .isEqualTo(15);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 7, 45, 90})
    void rejectsAStepThatDoesNotDivideAnHour(int step) {
        assertThat(asClinicA(() -> send(
                        mvc.put().uri(CLINIC + "/settings"),
                        "{\"defaultAppointmentMinutes\":30,\"slotStepMinutes\":" + step + ",\"version\":0}")))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactly("slotStepMinutes");
    }

    /** The view the agenda opens with for whoever has not chosen one: the day until the clinic changes it (V033). */
    @Test
    void storesTheDefaultAgendaViewAndKeepsItWhenItIsMissing() {
        assertThat(asClinicA(() -> mvc.get().uri(CLINIC + "/settings").exchange()))
                .bodyJson()
                .extractingPath("$.defaultAgendaView")
                .isEqualTo("DAY");

        assertThat(asClinicA(() -> send(
                        mvc.put().uri(CLINIC + "/settings"),
                        "{\"defaultAppointmentMinutes\":30,\"defaultAgendaView\":\"DAY_ROOM\",\"version\":0}")))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.defaultAgendaView")
                .isEqualTo("DAY_ROOM");
        assertThat(asClinicA(() ->
                        send(mvc.put().uri(CLINIC + "/settings"), "{\"defaultAppointmentMinutes\":45,\"version\":1}")))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.defaultAgendaView")
                .isEqualTo("DAY_ROOM");
        assertThat(asClinicB(() -> mvc.get().uri(CLINIC + "/settings").exchange()))
                .bodyJson()
                .extractingPath("$.defaultAgendaView")
                .isEqualTo("DAY");
    }

    /** Without a retention period of its own, the clinic keeps patient records for the platform's minimum, 15 years. */
    @Test
    void readsTheRetentionPeriodWithThePlatformsMinimumByDefault() {
        MvcTestResult result =
                asClinicA(() -> mvc.get().uri(CLINIC + "/settings").exchange());

        assertThat(result)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.retentionYears")
                .isNull();
        assertThat(result).bodyJson().extractingPath("$.minimumRetentionYears").isEqualTo(15);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.effectiveRetentionYears")
                .isEqualTo(15);
    }

    @Test
    void storesTheClinicsRetentionPeriod() {
        MvcTestResult raised = asClinicA(() -> send(mvc.put().uri(CLINIC + "/settings"), settings(15, 0)));

        assertThat(raised)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.retentionYears")
                .isEqualTo(15);
        assertThat(raised)
                .bodyJson()
                .extractingPath("$.effectiveRetentionYears")
                .isEqualTo(15);
        assertThat(raised)
                .bodyJson()
                .extractingPath("$.defaultAppointmentMinutes")
                .isEqualTo(45);
        MvcTestResult read = asClinicA(() -> mvc.get().uri(CLINIC + "/settings").exchange());
        assertThat(read).bodyJson().extractingPath("$.retentionYears").isEqualTo(15);
        assertThat(asClinicB(() -> mvc.get().uri(CLINIC + "/settings").exchange()))
                .bodyJson()
                .extractingPath("$.retentionYears")
                .isNull();
    }

    /**
     * Saving the other settings never changes the retention period: a request without it, or with it null, keeps the
     * stored one. Going back to the platform's minimum is an action of its own ({@link #resetsTheRetentionPeriodToThePlatformsMinimum}).
     */
    @Test
    void keepsTheRetentionPeriodWhenTheOtherSettingsAreSavedWithoutIt() {
        asClinicA(() -> send(mvc.put().uri(CLINIC + "/settings"), settings(15, 0)));

        MvcTestResult withoutIt = asClinicA(() -> send(
                mvc.put().uri(CLINIC + "/settings"),
                "{\"defaultAppointmentMinutes\":60,\"contactEmail\":\"recepcion@clinica-a.test\",\"version\":1}"));
        assertThat(withoutIt)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.defaultAppointmentMinutes")
                .isEqualTo(60);
        assertThat(withoutIt).bodyJson().extractingPath("$.contactEmail").isEqualTo("recepcion@clinica-a.test");
        assertThat(withoutIt).bodyJson().extractingPath("$.retentionYears").isEqualTo(15);

        MvcTestResult withNull = asClinicA(() -> send(mvc.put().uri(CLINIC + "/settings"), settings(null, 2)));
        assertThat(withNull)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.defaultAppointmentMinutes")
                .isEqualTo(45);
        assertThat(withNull).bodyJson().extractingPath("$.retentionYears").isEqualTo(15);
        MvcTestResult read = asClinicA(() -> mvc.get().uri(CLINIC + "/settings").exchange());
        assertThat(read).bodyJson().extractingPath("$.retentionYears").isEqualTo(15);
        assertThat(read).bodyJson().extractingPath("$.effectiveRetentionYears").isEqualTo(15);
    }

    @Test
    void resetsTheRetentionPeriodToThePlatformsMinimum() {
        asClinicA(() -> send(mvc.put().uri(CLINIC + "/settings"), settings(15, 0)));

        MvcTestResult reset = asClinicA(() -> send(mvc.post().uri(RETENTION_RESET), "{\"version\":1}"));

        assertThat(reset)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.retentionYears")
                .isNull();
        assertThat(reset).bodyJson().extractingPath("$.effectiveRetentionYears").isEqualTo(15);
        assertThat(reset)
                .bodyJson()
                .extractingPath("$.defaultAppointmentMinutes")
                .isEqualTo(45);
        assertThat(reset).bodyJson().extractingPath("$.version").isEqualTo(2);
        assertThat(asClinicA(() -> mvc.get().uri(CLINIC + "/settings").exchange()))
                .bodyJson()
                .extractingPath("$.retentionYears")
                .isNull();
    }

    /** Like any change of the settings, the reset is refused if the client read an older version, and needs one. */
    @Test
    void refusesAResetOfAnOldVersionOrWithoutOne() {
        asClinicA(() -> send(mvc.put().uri(CLINIC + "/settings"), settings(15, 0)));

        assertThat(asClinicA(() -> send(mvc.post().uri(RETENTION_RESET), "{\"version\":0}")))
                .hasStatus(HttpStatus.CONFLICT)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(asClinicA(() -> send(mvc.post().uri(RETENTION_RESET), "{}")))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactly("version");
        assertThat(asClinicA(() -> mvc.get().uri(CLINIC + "/settings").exchange()))
                .bodyJson()
                .extractingPath("$.retentionYears")
                .isEqualTo(15);
    }

    /** Below the legal minimum of 5 years, or above 100, the period is refused and nothing changes. */
    @Test
    void rejectsARetentionPeriodBelowFiveOrAboveAHundredYears() {
        for (int years : new int[] {4, 101}) {
            assertThat(asClinicA(() -> send(mvc.put().uri(CLINIC + "/settings"), settings(years, 0))))
                    .as("%d years", years)
                    .hasStatus(HttpStatus.BAD_REQUEST)
                    .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .bodyJson()
                    .extractingPath("$.errors[*].field")
                    .asArray()
                    .containsExactly("retentionYears");
        }
        MvcTestResult read = asClinicA(() -> mvc.get().uri(CLINIC + "/settings").exchange());
        assertThat(read).bodyJson().extractingPath("$.retentionYears").isNull();
        assertThat(read).bodyJson().extractingPath("$.version").isEqualTo(0);
    }

    /** The blocking period before destroying a blocked patient: 1 to 1200 months, none until the clinic sets it. */
    @Test
    void storesTheBlockingPeriodAndRejectsOneOutOfRange() {
        assertThat(asClinicA(() -> mvc.get().uri(CLINIC + "/settings").exchange()))
                .bodyJson()
                .extractingPath("$.erasureBlockingMonths")
                .isNull();
        for (int months : new int[] {0, 1201}) {
            assertThat(asClinicA(() -> send(mvc.put().uri(CLINIC + "/settings"), blocking(months, 0))))
                    .as("%d months", months)
                    .hasStatus(HttpStatus.BAD_REQUEST)
                    .bodyJson()
                    .extractingPath("$.errors[*].field")
                    .asArray()
                    .containsExactly("erasureBlockingMonths");
        }

        assertThat(asClinicA(() -> send(mvc.put().uri(CLINIC + "/settings"), blocking(12, 0))))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.erasureBlockingMonths")
                .isEqualTo(12);
        assertThat(asClinicA(() -> send(mvc.put().uri(CLINIC + "/settings"), settings(null, 1))))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.erasureBlockingMonths")
                .isEqualTo(12);
        assertThat(asClinicB(() -> mvc.get().uri(CLINIC + "/settings").exchange()))
                .bodyJson()
                .extractingPath("$.erasureBlockingMonths")
                .isNull();
    }

    private static String blocking(int months, long version) {
        return """
                {"defaultAppointmentMinutes":45,"erasureBlockingMonths":%d,"version":%d}""".formatted(months, version);
    }

    @Test
    void replacesTheWeekAndRejectsOverlaps() {
        assertThat(asClinicA(() -> send(
                        mvc.put().uri(HOURS),
                        "{\"slots\":[{\"dayOfWeek\":\"MONDAY\",\"openingTime\":\"16:00\",\"closingTime\":\"20:00\"},"
                                + "{\"dayOfWeek\":\"MONDAY\",\"openingTime\":\"09:00\",\"closingTime\":\"14:00\"}]}")))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$[*].openingTime")
                .asArray()
                .containsExactly("09:00:00", "16:00:00");
        assertThat(asClinicA(() -> send(
                        mvc.put().uri(HOURS),
                        "{\"slots\":[{\"dayOfWeek\":\"MONDAY\",\"openingTime\":\"09:00\",\"closingTime\":\"14:00\"},"
                                + "{\"dayOfWeek\":\"MONDAY\",\"openingTime\":\"13:00\",\"closingTime\":\"18:00\"}]}")))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Horario no válido");
        assertThat(asClinicA(() -> mvc.get().uri(HOURS).exchange()))
                .bodyJson()
                .extractingPath("$.length()")
                .isEqualTo(2);
    }

    /**
     * Times count in whole minutes: seconds and fractions are dropped before the check, so a slot shorter than a minute
     * is refused with 400, never stored rounded by PostgreSQL to an empty slot (a 500).
     */
    @Test
    void dropsSecondsFromTheTimes() {
        assertThat(asClinicA(() -> send(
                        mvc.put().uri(HOURS),
                        "{\"slots\":[{\"dayOfWeek\":\"MONDAY\",\"openingTime\":\"09:00:30\","
                                + "\"closingTime\":\"14:00:59.9999999\"}]}")))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$[0]")
                .isEqualTo(Map.of("dayOfWeek", "MONDAY", "openingTime", "09:00:00", "closingTime", "14:00:00"));
        assertThat(asClinicA(() -> send(
                        mvc.put().uri(HOURS),
                        "{\"slots\":[{\"dayOfWeek\":\"MONDAY\",\"openingTime\":\"09:00:00.0000001\","
                                + "\"closingTime\":\"09:00:00.0000004\"}]}")))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Horario no válido");
        assertThat(asClinicA(() -> mvc.get().uri(HOURS).exchange()))
                .bodyJson()
                .extractingPath("$[*].closingTime")
                .asArray()
                .containsExactly("14:00:00");
    }

    @Test
    void rejectsAnIncompleteSlotAndAnUnknownDay() {
        assertThat(asClinicA(() -> send(
                        mvc.put().uri(HOURS), "{\"slots\":[{\"dayOfWeek\":\"MONDAY\",\"openingTime\":\"09:00\"}]}")))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactly("slots[0].closingTime");
        assertThat(
                        asClinicA(
                                () -> send(
                                        mvc.put().uri(HOURS),
                                        "{\"slots\":[{\"dayOfWeek\":\"FUNDAY\",\"openingTime\":\"09:00\",\"closingTime\":\"14:00\"}]}")))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void createsARoomAndReturnsItsLocation() throws Exception {
        MvcTestResult result =
                asClinicA(() -> send(mvc.post().uri(LOCATIONS), "{\"name\":\" Gabinete 1 \",\"color\":\"#1E88E5\"}"));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        String body = result.getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isEqualTo(LOCATIONS + "/" + id);
        assertThat((String) JsonPath.read(body, "$.name")).isEqualTo("Gabinete 1");
        assertThat((String) JsonPath.read(body, "$.status")).isEqualTo("ACTIVE");
    }

    @Test
    void reportsARepeatedRoomNameAndAnUnknownRoom() {
        asClinicA(() -> send(mvc.post().uri(LOCATIONS), "{\"name\":\"Gabinete 1\"}"));

        assertThat(asClinicA(() -> send(mvc.post().uri(LOCATIONS), "{\"name\":\"gabinete 1\"}")))
                .hasStatus(HttpStatus.CONFLICT)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Nombre de gabinete repetido");
        assertThat(asClinicA(() -> mvc.get()
                        .uri(LOCATIONS + "/0190a6e8-0000-7000-8000-0000000000aa")
                        .exchange()))
                .hasStatus(HttpStatus.NOT_FOUND)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Gabinete no encontrado");
    }

    @Test
    void rejectsAnInvalidRoom() {
        assertThat(asClinicA(() -> send(mvc.post().uri(LOCATIONS), "{\"name\":\"\",\"color\":\"azul\"}")))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactlyInAnyOrder("name", "color");
    }

    /**
     * A name of Unicode spaces, which {@code strip()} would leave empty, is blank for {@code @NotBlank} too (Hibernate
     * Validator uses {@code String.isBlank()}). U+0000, which PostgreSQL refuses in text, would otherwise be a 500.
     */
    @Test
    void rejectsNamesOfUnicodeSpacesOrWithControlCharacters() {
        // JSON escapes: the request carries the characters themselves once parsed.
        for (String name : new String[] {"\\u2003\\u3000", "Gabinete\\u0000"}) {
            assertThat(asClinicA(() -> send(mvc.post().uri(LOCATIONS), "{\"name\":\"" + name + "\"}")))
                    .hasStatus(HttpStatus.BAD_REQUEST)
                    .bodyJson()
                    .extractingPath("$.errors[*].field")
                    .asArray()
                    .containsExactly("name");
        }
        assertThat(asClinicA(() -> send(
                        mvc.put().uri(CLINIC), "{\"name\":\"\\u3000\",\"timezone\":\"Europe/Madrid\",\"version\":0}")))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactly("name");
        assertThat(asClinicA(() -> mvc.get().uri(LOCATIONS).exchange()))
                .bodyJson()
                .extractingPath("$.page.totalElements")
                .isEqualTo(0);
    }

    @Test
    void deactivatesAndListsRoomsByStatus() throws Exception {
        MvcTestResult created = asClinicA(() -> send(mvc.post().uri(LOCATIONS), "{\"name\":\"Gabinete 1\"}"));
        String id = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        assertThat(asClinicA(() -> send(mvc.post().uri(LOCATIONS + "/" + id + "/deactivation"), "{\"version\":0}")))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("INACTIVE");
        assertThat(asClinicA(() -> send(mvc.post().uri(LOCATIONS + "/" + id + "/activation"), "{\"version\":0}")))
                .hasStatus(HttpStatus.CONFLICT);
        assertThat(asClinicA(() -> mvc.get().uri(LOCATIONS + "?status=ACTIVE").exchange()))
                .bodyJson()
                .extractingPath("$.page.totalElements")
                .isEqualTo(0);
        assertThat(asClinicA(() -> mvc.get().uri(LOCATIONS + "?status=INACTIVE").exchange()))
                .bodyJson()
                .extractingPath("$.content[0].id")
                .isEqualTo(id);
    }

    @Test
    void rejectsSortingRoomsByAnUnknownProperty() {
        assertThat(asClinicA(() -> mvc.get().uri(LOCATIONS + "?sort=tenantId").exchange()))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Orden no válido");
    }

    /** Settings with 45-minute appointments, no contact details and {@code retentionYears}, or none. */
    static String settings(Integer retentionYears, long version) {
        return "{\"defaultAppointmentMinutes\":45,\"contactEmail\":\"\",\"contactPhone\":\"\",\"retentionYears\":"
                + retentionYears + ",\"version\":" + version + "}";
    }

    static MvcTestResult send(MockMvcRequestBuilder request, String json) {
        return request.contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }
}
