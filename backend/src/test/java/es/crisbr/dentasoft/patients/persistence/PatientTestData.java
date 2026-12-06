package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.TestData;
import java.time.LocalDate;

/** Invented patients for the tests of this module: never a real person's data, not even a real document. */
final class PatientTestData {

    private PatientTestData() {}

    /**
     * Invented patient number {@code n}, unsaved, with record number {@code n + 1}. Call it with a clinic active: the
     * index of the document is the clinic's.
     */
    static Patient patient(int n, NationalIds nationalIds) {
        TestData.Person person = TestData.person(n);
        Patient patient = new Patient(n + 1, person.givenName(), person.familyName());
        patient.setBirthDate(LocalDate.of(1980, 1, 1).plusDays(n));
        patient.setEmail(person.email());
        patient.setNationalId(nationalIds.of(document(n)));
        return patient;
    }

    /** An invented document: zeros and the patient's number, never a real DNI or NIE. */
    static String document(int n) {
        return "X000000%dT".formatted(n % 10);
    }
}
