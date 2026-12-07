package es.crisbr.dentasoft.patients.internal;

import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.patients.persistence.ConsentPurposeSetting;
import es.crisbr.dentasoft.patients.persistence.ConsentPurposeSettingRepository;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which of the closed list of consent purposes the active clinic offers (M04-T07, ADR 0031). A clinic never creates
 * purposes: it only turns the existing ones off and on. A purpose without a stored choice is offered.
 *
 * <p>Turning a purpose off changes no consent. {@link Consents} refuses new grants for it and answers "no" for it, and
 * turning it on again lets each patient's last record decide again. Only {@code ADMIN_CLINICA} reads and changes the
 * choices here; the consents of a patient carry whether each purpose is offered for the roles that record them.
 */
@Service
@PreAuthorize("hasRole('ADMIN_CLINICA')")
public class ConsentPurposes {

    private final ConsentPurposeSettingRepository settings;

    ConsentPurposes(ConsentPurposeSettingRepository settings) {
        this.settings = settings;
    }

    /** Every purpose, in the order of {@link ContactPurpose}, and whether the clinic offers it. */
    @Transactional(readOnly = true)
    public List<PurposeDetails> list() {
        Map<ContactPurpose, Boolean> offered = offeredByPurpose(settings);
        return Arrays.stream(ContactPurpose.values())
                .map(purpose -> new PurposeDetails(purpose, offered.getOrDefault(purpose, true)))
                .toList();
    }

    /**
     * Offers, or stops offering, {@code purpose}. Choosing what is already stored changes nothing.
     *
     * @return every purpose, as {@link #list()} gives them after the change
     * @throws ConsentPurposeConflictException if someone else changed the same purpose at the same time
     */
    @Transactional
    public List<PurposeDetails> choose(ContactPurpose purpose, boolean offered) {
        try {
            Optional<ConsentPurposeSetting> stored = settings.findByPurpose(purpose);
            if (stored.isEmpty() && offered) {
                // No row means offered: there is nothing to store, nor to audit.
                return list();
            }
            ConsentPurposeSetting setting = stored.orElseGet(() -> new ConsentPurposeSetting(purpose, offered));
            setting.setOffered(offered);
            settings.saveAndFlush(setting);
        } catch (DataIntegrityViolationException | ObjectOptimisticLockingFailureException concurrent) {
            // Another request stored the first choice for this purpose, or changed it, after this one read it.
            throw new ConsentPurposeConflictException();
        }
        return list();
    }

    /** The stored choices of the active clinic; a purpose that is missing is offered. */
    static Map<ContactPurpose, Boolean> offeredByPurpose(ConsentPurposeSettingRepository settings) {
        return settings.findAll().stream()
                .collect(Collectors.toMap(
                        ConsentPurposeSetting::getPurpose, ConsentPurposeSetting::isOffered, (a, b) -> a));
    }

    /** A purpose and whether the clinic offers it. */
    public record PurposeDetails(ContactPurpose purpose, boolean offered) {}
}
