package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.ConsentMethod;
import es.crisbr.dentasoft.patients.ContactChannel;
import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's rows of {@code consent_record} (V020, M04-T04). */
class ConsentRecordIsolationTests extends TenantIsolationTest<ConsentRecord> {

    @Autowired
    private ConsentRecordRepository records;

    @Autowired
    private ConsentTextRepository texts;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private NationalIds nationalIds;

    @Override
    protected JpaRepository<ConsentRecord, UUID> repository() {
        return records;
    }

    @Override
    protected String table() {
        return "consent_record";
    }

    /** Its patient and the text it accepts first, in the same clinic and transaction. */
    @Override
    protected ConsentRecord newEntity(int n) {
        UUID patient = patients.save(PatientTestData.patient(n, nationalIds)).getId();
        UUID text = texts.saveAndFlush(
                        new ConsentText(ContactPurpose.APPOINTMENT_REMINDERS, "es", n + 1, "Texto inventado " + n))
                .getId();
        return ConsentRecord.grant(
                patient,
                ContactPurpose.APPOINTMENT_REMINDERS,
                ContactChannel.EMAIL,
                ConsentMethod.IN_PERSON,
                text,
                null,
                null);
    }

    /** A record has nothing to change (every column is {@code updatable = false}): only the JPQL update is tried. */
    @Override
    protected void modify(ConsentRecord record) {}

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "consent_text", "patient");
    }
}
