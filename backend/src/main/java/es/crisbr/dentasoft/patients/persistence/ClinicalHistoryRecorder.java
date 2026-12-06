package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.AllergyWithdrawalReason;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Stores a medical history or an allergy together with the copy of the version it leaves (V019). Clinical data is never
 * overwritten: the previous versions stay in {@link MedicalHistoryVersion} and {@link AllergyVersion}. The database
 * refuses, at commit, any insert or update of either without its copy.
 *
 * <p>Call it in the transaction of the change, after changing the entity. A call that changes nothing would store a
 * second copy of the same version, which the database refuses: the caller skips it.
 */
@Component
public class ClinicalHistoryRecorder {

    private final MedicalHistoryRepository histories;
    private final MedicalHistoryVersionRepository historyVersions;
    private final AllergyRepository allergies;
    private final AllergyVersionRepository allergyVersions;

    ClinicalHistoryRecorder(
            MedicalHistoryRepository histories,
            MedicalHistoryVersionRepository historyVersions,
            AllergyRepository allergies,
            AllergyVersionRepository allergyVersions) {
        this.histories = histories;
        this.historyVersions = historyVersions;
        this.allergies = allergies;
        this.allergyVersions = allergyVersions;
    }

    /**
     * Stores {@code history} and its copy.
     *
     * @throws org.springframework.orm.ObjectOptimisticLockingFailureException if it changed since it was read
     */
    public MedicalHistory record(MedicalHistory history, ClinicalChange change) {
        if (change == ClinicalChange.WITHDRAWN) {
            throw new IllegalArgumentException("A medical history is not withdrawn on its own");
        }
        MedicalHistory stored = histories.saveAndFlush(history);
        historyVersions.saveAndFlush(new MedicalHistoryVersion(stored, change));
        return stored;
    }

    /**
     * Stores {@code allergy} and its copy.
     *
     * @param withdrawalReason required for {@link ClinicalChange#WITHDRAWN}, and only for it
     * @throws org.springframework.orm.ObjectOptimisticLockingFailureException if it changed since it was read
     */
    public Allergy record(Allergy allergy, ClinicalChange change, @Nullable AllergyWithdrawalReason withdrawalReason) {
        if ((change == ClinicalChange.WITHDRAWN) != allergy.isDeleted()) {
            throw new IllegalArgumentException("Only a withdrawn allergy is recorded as withdrawn");
        }
        Allergy stored = allergies.saveAndFlush(allergy);
        allergyVersions.saveAndFlush(new AllergyVersion(stored, change, withdrawalReason));
        return stored;
    }
}
