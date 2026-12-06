package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's rows of {@code consent_text} (V020, M04-T04). */
class ConsentTextIsolationTests extends TenantIsolationTest<ConsentText> {

    @Autowired
    private ConsentTextRepository texts;

    @Override
    protected JpaRepository<ConsentText, UUID> repository() {
        return texts;
    }

    @Override
    protected String table() {
        return "consent_text";
    }

    @Override
    protected ConsentText newEntity(int n) {
        return new ConsentText(ContactPurpose.MARKETING, "es", n + 1, "Texto legal inventado " + (n + 1));
    }

    /** A text has nothing to change (every column is {@code updatable = false}): only the JPQL update is tried. */
    @Override
    protected void modify(ConsentText text) {}

    @Override
    protected List<String> tablesToClean() {
        return List.of(table());
    }
}
