package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's choices of {@code consent_purpose_setting} (V024, M04-T07). */
class ConsentPurposeSettingIsolationTests extends TenantIsolationTest<ConsentPurposeSetting> {

    @Autowired
    private ConsentPurposeSettingRepository settings;

    @Override
    protected JpaRepository<ConsentPurposeSetting, UUID> repository() {
        return settings;
    }

    @Override
    protected String table() {
        return "consent_purpose_setting";
    }

    /** Both clinics choose the same purpose: the unique key is per clinic. */
    @Override
    protected ConsentPurposeSetting newEntity(int n) {
        return new ConsentPurposeSetting(ContactPurpose.MARKETING, n == 0);
    }

    @Override
    protected void modify(ConsentPurposeSetting setting) {
        setting.setOffered(!setting.isOffered());
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of(table());
    }
}
