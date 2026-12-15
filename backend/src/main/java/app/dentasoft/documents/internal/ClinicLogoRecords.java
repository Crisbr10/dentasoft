package app.dentasoft.documents.internal;

import app.dentasoft.documents.ClinicLogoState;
import app.dentasoft.documents.ClinicLogos;
import app.dentasoft.documents.persistence.ClinicLogoRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link ClinicLogos}: every member of the clinic sees its logo (M05-T06, ADR 0036). */
@Service
@PreAuthorize(ClinicLogoRecords.MEMBER)
class ClinicLogoRecords implements ClinicLogos {

    static final String MEMBER = "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION', 'FACTURACION')";

    private final ClinicLogoRepository logos;

    ClinicLogoRecords(ClinicLogoRepository logos) {
        this.logos = logos;
    }

    @Override
    @Transactional(readOnly = true)
    public ClinicLogoState state() {
        return LogoStates.of(logos.findAllByOrderByCreatedAtDescIdDesc());
    }
}
