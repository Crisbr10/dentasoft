package app.dentasoft.patients.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.patients.AdministrativeSex;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import org.hibernate.annotations.SQLRestriction;
import org.jspecify.annotations.Nullable;

/**
 * A patient of the active clinic ({@code patient}, V016), named after FHIR {@code Patient}.
 *
 * <p>The national identity document is encrypted (ADR 0026) and searched through its blind index, which
 * {@link #setNationalId} always stores with it. Never deleted: a patient who leaves is deactivated
 * ({@link #deactivate}, M04-T05).
 *
 * <p>A blocked patient ({@link #block}, M04-T08, ADR 0039) does not exist for the application: the restriction below
 * leaves them out of every lookup, query and search, so nothing reads or changes them until {@code destroy_patient}
 * deletes them. Only the legal export reads them, through {@link PatientRepository#findBlockedById}.
 *
 * <p>No {@code toString()}: it would put personal data in logs and error messages.
 */
@Entity
@AuditedEntity(AuditEntityType.PATIENT)
@Table(name = "patient")
@SQLRestriction("blocked_at IS NULL")
public class Patient extends TenantScopedEntity {

    /** The number of the clinical record, consecutive within the clinic. A record keeps its number. */
    @Column(name = "record_number", nullable = false, updatable = false)
    private long recordNumber;

    @Column(name = "given_name", nullable = false, length = 100)
    private String givenName;

    @Column(name = "family_name", nullable = false, length = 150)
    private String familyName;

    /** Both names as searches compare them ({@link PatientSearchTerms#name}); kept in step by the setters. */
    @Column(name = "name_search", nullable = false)
    private String nameSearch;

    @Column(name = "birth_date")
    private @Nullable LocalDate birthDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "sex", nullable = false, length = 10)
    private AdministrativeSex sex = AdministrativeSex.UNKNOWN;

    @Convert(converter = EncryptedColumns.PatientNationalId.class)
    @Column(name = "national_id")
    private @Nullable String nationalId;

    @Column(name = "national_id_hash", length = 64)
    private @Nullable String nationalIdHash;

    @Column(name = "phone", length = 20)
    private @Nullable String phone;

    /** The telephone as searches compare it ({@link PatientSearchTerms#phone}); kept in step by {@link #setPhone}. */
    @Column(name = "phone_search", length = 20)
    private @Nullable String phoneSearch;

    @Column(name = "email", length = 254)
    private @Nullable String email;

    @Column(name = "address_line", length = 200)
    private @Nullable String addressLine;

    @Column(name = "postal_code", length = 10)
    private @Nullable String postalCode;

    @Column(name = "city", length = 100)
    private @Nullable String city;

    @Column(name = "province", length = 100)
    private @Nullable String province;

    /** ISO 3166-1 alpha-2. */
    @Column(name = "country_code", length = 2)
    private @Nullable String countryCode;

    /** ISO 639-1 code of the language the clinic writes to the patient in; {@code null} for the clinic's. */
    @Column(name = "preferred_language", length = 2)
    private @Nullable String preferredLanguage;

    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    /** When the patient was blocked; the database writes the transaction's time, whatever is sent (V030). */
    @Column(name = "blocked_at")
    private @Nullable Instant blockedAt;

    protected Patient() {}

    public Patient(long recordNumber, String givenName, String familyName) {
        this.recordNumber = recordNumber;
        this.givenName = givenName;
        this.familyName = familyName;
        this.nameSearch = PatientSearchTerms.name(givenName, familyName);
    }

    public long getRecordNumber() {
        return recordNumber;
    }

    public String getGivenName() {
        return givenName;
    }

    public void setGivenName(String givenName) {
        this.givenName = givenName;
        this.nameSearch = PatientSearchTerms.name(givenName, familyName);
    }

    public String getFamilyName() {
        return familyName;
    }

    public void setFamilyName(String familyName) {
        this.familyName = familyName;
        this.nameSearch = PatientSearchTerms.name(givenName, familyName);
    }

    /** Both names in lower case and without diacritics, as {@code patient.name_search} holds them. */
    public String getNameSearch() {
        return nameSearch;
    }

    public @Nullable LocalDate getBirthDate() {
        return birthDate;
    }

    public void setBirthDate(@Nullable LocalDate birthDate) {
        this.birthDate = birthDate;
    }

    public AdministrativeSex getSex() {
        return sex;
    }

    public void setSex(AdministrativeSex sex) {
        this.sex = sex;
    }

    /** The normalized national identity document, decrypted. */
    public @Nullable String getNationalId() {
        return nationalId;
    }

    /** The blind index of the document, which {@link PatientRepository#findAllByNationalIdHash} searches. */
    public @Nullable String getNationalIdHash() {
        return nationalIdHash;
    }

    /**
     * Stores the document and its index together; {@code null} removes both. {@link NationalIds#of} makes it, for
     * the active clinic.
     */
    public void setNationalId(@Nullable IndexedNationalId nationalId) {
        this.nationalId = nationalId == null ? null : nationalId.value();
        this.nationalIdHash = nationalId == null ? null : nationalId.hash();
    }

    public @Nullable String getPhone() {
        return phone;
    }

    public void setPhone(@Nullable String phone) {
        this.phone = phone;
        this.phoneSearch = PatientSearchTerms.phone(phone);
    }

    /** The telephone with digits only and without the Spanish prefix, as {@code patient.phone_search} holds it. */
    public @Nullable String getPhoneSearch() {
        return phoneSearch;
    }

    public @Nullable String getEmail() {
        return email;
    }

    public void setEmail(@Nullable String email) {
        this.email = email;
    }

    public @Nullable String getAddressLine() {
        return addressLine;
    }

    public void setAddressLine(@Nullable String addressLine) {
        this.addressLine = addressLine;
    }

    public @Nullable String getPostalCode() {
        return postalCode;
    }

    public void setPostalCode(@Nullable String postalCode) {
        this.postalCode = postalCode;
    }

    public @Nullable String getCity() {
        return city;
    }

    public void setCity(@Nullable String city) {
        this.city = city;
    }

    public @Nullable String getProvince() {
        return province;
    }

    public void setProvince(@Nullable String province) {
        this.province = province;
    }

    public @Nullable String getCountryCode() {
        return countryCode;
    }

    public void setCountryCode(@Nullable String countryCode) {
        this.countryCode = countryCode;
    }

    public @Nullable String getPreferredLanguage() {
        return preferredLanguage;
    }

    public void setPreferredLanguage(@Nullable String preferredLanguage) {
        this.preferredLanguage = preferredLanguage;
    }

    /** When the patient was deactivated; {@code null} while the record is in use. */
    public @Nullable Instant getDeletedAt() {
        return deletedAt;
    }

    /** Whether the patient is deactivated (soft-deleted). */
    public boolean isDeleted() {
        return deletedAt != null;
    }

    /**
     * Deactivates the patient: the row stays, as clinical data is never deleted. The database refuses it without its
     * {@link PatientStatusChange} for the version it leaves (V021).
     */
    public void deactivate(Instant when) {
        this.deletedAt = when;
    }

    /** Puts a deactivated patient back in use, exactly as they were. Needs its {@link PatientStatusChange} too. */
    public void reactivate() {
        this.deletedAt = null;
    }

    /**
     * Blocks the patient once their retention period has expired, deactivating them if they were in use. Needs its
     * {@link PatientErasure}, saved first in the same transaction, and, if the patient was in use, its
     * {@link PatientStatusChange}. After the transaction the patient is no longer found.
     */
    public void block(Instant when) {
        if (deletedAt == null) {
            this.deletedAt = when;
        }
        this.blockedAt = when;
    }

    /** When the patient was blocked; {@code null} for every patient the application can see. */
    public @Nullable Instant getBlockedAt() {
        return blockedAt;
    }
}
