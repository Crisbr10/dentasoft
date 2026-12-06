package es.crisbr.dentasoft.tenancy.internal;

import es.crisbr.dentasoft.tenancy.ClinicRetention;
import es.crisbr.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link ClinicRetention} from the platform's minimum and the active clinic's settings. */
@Service
@EnableConfigurationProperties(RetentionProperties.class)
@PreAuthorize(ConfigurationRoles.MEMBER)
class ClinicRetentionSettings implements ClinicRetention {

    private final RetentionProperties properties;
    private final ClinicSettingsRepository settings;

    ClinicRetentionSettings(RetentionProperties properties, ClinicSettingsRepository settings) {
        this.properties = properties;
        this.settings = settings;
    }

    @Override
    public int minimumYears() {
        return properties.minimumYears();
    }

    /** Row Level Security shows only the active clinic's settings, created with the clinic (M01-T05). */
    @Override
    @Transactional(readOnly = true)
    public int effectiveYears() {
        return settings.findAll().stream()
                .findFirst()
                .map(current -> properties.effectiveYears(current.getRetentionYears()))
                .orElseThrow(() -> new IllegalStateException("The active clinic has no settings"));
    }
}
