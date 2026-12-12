import { DocumentDetails } from '../../api/models/document-details';
import { ClinicRole, hasAnyRole } from '../../core/clinic/active-clinic';

// What the documents screens check before asking the backend, which checks everything again
// (documents.internal.DocumentUploads, DocumentRecords). The screens only spare the user an upload
// that would be refused, and hide what a role cannot use.

export type DocumentCategory = NonNullable<DocumentDetails['category']>;
export type ScanStatus = NonNullable<DocumentDetails['scanStatus']>;

/**
 * The largest document, in megabytes: `dentasoft.documents.max-size` of the backend
 * (application.yml). The only place the screen writes it; scripts/document-limits.test.mjs fails
 * when the two differ.
 */
export const MAX_UPLOAD_MEGABYTES = 20;
export const MAX_UPLOAD_BYTES = MAX_UPLOAD_MEGABYTES * 1024 * 1024;

/** The longest file name the backend keeps (documents.internal.UploadedFileName). */
const MAX_NAME_LENGTH = 255;

/** The types the backend accepts, by content (DocumentMediaType): JPEG, PNG and PDF. */
const ACCEPTED_TYPES: readonly string[] = ['image/jpeg', 'image/png', 'application/pdf'];
const ACCEPTED_EXTENSIONS: readonly string[] = ['.jpg', '.jpeg', '.png', '.pdf'];

/** For the file picker: the same types, by type and by extension. */
export const ACCEPT_ATTRIBUTE = [...ACCEPTED_TYPES, ...ACCEPTED_EXTENSIONS].join(',');

/** Clinical categories: only ODONTOLOGO and HIGIENISTA see or upload them. */
export const CLINICAL_CATEGORIES: readonly DocumentCategory[] = [
  'RADIOGRAPH',
  'PHOTO',
  'REPORT',
  'OTHER',
];
export const ADMINISTRATIVE_CATEGORIES: readonly DocumentCategory[] = ['CONSENT', 'QUOTE'];

const CLINICAL_ROLES: readonly ClinicRole[] = ['ODONTOLOGO', 'HIGIENISTA'];
const ADMINISTRATIVE_UPLOADERS: readonly ClinicRole[] = ['ADMIN_CLINICA', 'RECEPCION'];

/** The categories a user with these roles sees: every member sees the administrative ones. */
export function visibleCategories(roles: readonly ClinicRole[]): readonly DocumentCategory[] {
  return hasAnyRole(roles, CLINICAL_ROLES)
    ? [...CLINICAL_CATEGORIES, ...ADMINISTRATIVE_CATEGORIES]
    : ADMINISTRATIVE_CATEGORIES;
}

/** The categories a user with these roles may upload: none for FACTURACION alone. */
export function uploadableCategories(roles: readonly ClinicRole[]): readonly DocumentCategory[] {
  if (hasAnyRole(roles, CLINICAL_ROLES)) {
    return [...CLINICAL_CATEGORIES, ...ADMINISTRATIVE_CATEGORIES];
  }
  return hasAnyRole(roles, ADMINISTRATIVE_UPLOADERS) ? ADMINISTRATIVE_CATEGORIES : [];
}

/** Why a file cannot be uploaded, as a translation key under `documents.upload.refused`. */
export type FileRefusal = 'empty' | 'tooLarge' | 'type' | 'name';

/**
 * Checks a file before uploading it. The type is the one the browser reports, or the extension
 * when it reports none; the backend detects the real one from the content.
 */
export function refusalOf(file: Pick<File, 'name' | 'size' | 'type'>): FileRefusal | null {
  if (file.size === 0) {
    return 'empty';
  }
  if (file.size > MAX_UPLOAD_BYTES) {
    return 'tooLarge';
  }
  if (file.name.length === 0 || file.name.length > MAX_NAME_LENGTH) {
    return 'name';
  }
  const name = file.name.toLowerCase();
  const accepted = file.type
    ? ACCEPTED_TYPES.includes(file.type)
    : ACCEPTED_EXTENSIONS.some((extension) => name.endsWith(extension));
  return accepted ? null : 'type';
}

/** Whether the browser shows it as an image (`<img>`); the rest are PDF. */
export function isImage(document: DocumentDetails): boolean {
  return document.mediaType?.startsWith('image/') === true;
}
