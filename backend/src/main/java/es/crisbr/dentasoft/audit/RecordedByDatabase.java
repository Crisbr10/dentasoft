package es.crisbr.dentasoft.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A field of an {@link AuditedEntity} whose changes the database records itself, with a trigger that takes the values
 * before and after from the row: an update that changes it gets no entry from the application, so there is one entry
 * per change. A membership's roles are one ({@code clinic_membership_roles_audit}, V018, M02-T13).
 *
 * <p>Only on a field a trigger records for every update the application makes: otherwise those changes would go
 * unrecorded. {@code ClinicMembershipAuditTests} checks the one there is.
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RecordedByDatabase {}
