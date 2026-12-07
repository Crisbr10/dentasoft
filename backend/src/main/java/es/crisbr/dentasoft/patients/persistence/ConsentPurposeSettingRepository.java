package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.ContactPurpose;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** The purposes the active clinic has chosen to offer or not: Hibernate and Row Level Security only show its own. */
public interface ConsentPurposeSettingRepository extends JpaRepository<ConsentPurposeSetting, UUID> {

    Optional<ConsentPurposeSetting> findByPurpose(ContactPurpose purpose);
}
