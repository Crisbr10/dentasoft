package es.crisbr.dentasoft.patients.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Medical histories of the active clinic's patients: Hibernate and Row Level Security only ever show its own. */
public interface MedicalHistoryRepository extends JpaRepository<MedicalHistory, UUID> {}
