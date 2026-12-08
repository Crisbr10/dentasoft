package es.crisbr.dentasoft.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import es.crisbr.dentasoft.tenancy.NoActiveClinicException;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StorageKeyTests {

    private static final UUID CLINIC = UUID.fromString("01900000-0000-7000-8000-00000000000a");
    private static final UUID PATIENT = UUID.fromString("01900000-0000-7000-8000-00000000000b");
    private static final UUID DOCUMENT = UUID.fromString("01900000-0000-7000-8000-00000000000c");

    @Test
    void isTheActiveClinicFollowedByIdentifiersOnly() {
        StorageKey key = TenantContext.callAs(CLINIC, () -> StorageKey.forDocument(PATIENT, DOCUMENT));

        assertThat(key.value()).isEqualTo(CLINIC + "/patients/" + PATIENT + "/" + DOCUMENT);
        assertThat(key.clinicId()).isEqualTo(CLINIC);
        assertThat(key).hasToString(key.value());
    }

    @Test
    void needsAnActiveClinic() {
        assertThatThrownBy(() -> StorageKey.forDocument(PATIENT, DOCUMENT)).isInstanceOf(NoActiveClinicException.class);
    }

    @Test
    void isEqualOnlyForTheSameClinicPatientAndDocument() {
        StorageKey key = TenantContext.callAs(CLINIC, () -> StorageKey.forDocument(PATIENT, DOCUMENT));
        StorageKey same = TenantContext.callAs(CLINIC, () -> StorageKey.forDocument(PATIENT, DOCUMENT));
        StorageKey otherClinic =
                TenantContext.callAs(UUID.randomUUID(), () -> StorageKey.forDocument(PATIENT, DOCUMENT));

        assertThat(key).isEqualTo(same).hasSameHashCodeAs(same).isNotEqualTo(otherClinic);
    }
}
