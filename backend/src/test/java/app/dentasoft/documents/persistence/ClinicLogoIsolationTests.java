package app.dentasoft.documents.persistence;

import app.dentasoft.documents.DocumentMediaType;
import app.dentasoft.tenancy.TenantIsolationTest;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads, replaces nor removes another clinic's logo (V026, M05-T06). */
class ClinicLogoIsolationTests extends TenantIsolationTest<ClinicLogo> {

    @Autowired
    private ClinicLogoRepository logos;

    @Override
    protected JpaRepository<ClinicLogo, UUID> repository() {
        return logos;
    }

    @Override
    protected String table() {
        return "clinic_logo";
    }

    @Override
    protected ClinicLogo newEntity(int n) {
        return ClinicLogo.uploaded(
                UUID.randomUUID(), DocumentMediaType.PNG, 1024 + n, "0".repeat(64), 200, 100, Instant.now());
    }

    @Override
    protected void modify(ClinicLogo logo) {
        logo.cleaned(512, "1".repeat(64), Instant.now());
    }
}
