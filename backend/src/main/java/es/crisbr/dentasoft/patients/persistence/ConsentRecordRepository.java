package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.ContactChannel;
import es.crisbr.dentasoft.patients.ContactPurpose;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * The active clinic's consent records: Hibernate and Row Level Security only ever show its own. Records are only
 * inserted; the last one of a patient, purpose and channel is the current state.
 */
public interface ConsentRecordRepository extends JpaRepository<ConsentRecord, UUID> {

    /** The current state of the patient for {@code purpose} on {@code channel}: their last record, if any. */
    Optional<ConsentRecord> findFirstByPatientIdAndPurposeAndChannelOrderBySequenceNumberDesc(
            UUID patientId, ContactPurpose purpose, ContactChannel channel);

    /** The current state of the patient for every purpose and channel that has records: the last record of each. */
    @Query("""
            select c from ConsentRecord c
            where c.patientId = :patientId
              and c.sequenceNumber = (
                  select max(o.sequenceNumber) from ConsentRecord o
                  where o.patientId = c.patientId and o.purpose = c.purpose and o.channel = c.channel)
            order by c.purpose, c.channel
            """)
    List<ConsentRecord> findCurrentOfPatient(UUID patientId);

    /** Every record of the patient, oldest first. */
    List<ConsentRecord> findByPatientIdOrderBySequenceNumber(UUID patientId);
}
