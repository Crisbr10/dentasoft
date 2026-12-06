package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.ContactPurpose;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** The active clinic's legal texts: Hibernate and Row Level Security only ever show its own. */
public interface ConsentTextRepository extends JpaRepository<ConsentText, UUID> {

    /** The highest version of the clinic's texts of {@code purpose} in {@code language}, or 0 if there is none. */
    @Query("""
            select coalesce(max(t.textVersion), 0) from ConsentText t
            where t.purpose = :purpose and t.language = :language
            """)
    int findLastVersion(ContactPurpose purpose, String language);

    /** Every version of every text: by purpose and language, newest first. */
    @Query("select t from ConsentText t order by t.purpose, t.language, t.textVersion desc")
    List<ConsentText> findAllInOrder();
}
