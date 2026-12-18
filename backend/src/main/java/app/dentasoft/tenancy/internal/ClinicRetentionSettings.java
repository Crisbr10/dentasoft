package app.dentasoft.tenancy.internal;

import app.dentasoft.tenancy.ClinicRetention;
import app.dentasoft.tenancy.persistence.ClinicSettings;
import app.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import java.util.OptionalInt;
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
        return properties.effectiveYears(active().getRetentionYears());
    }

    @Override
    @Transactional(readOnly = true)
    public OptionalInt erasureBlockingMonths() {
        Integer months = active().getErasureBlockingMonths();
        return months == null ? OptionalInt.empty() : OptionalInt.of(months);
    }

    private ClinicSettings active() {
        return settings.findAll().stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("The active clinic has no settings"));
    }
}
