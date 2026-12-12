import {
  ACCEPT_ATTRIBUTE,
  MAX_UPLOAD_BYTES,
  refusalOf,
  uploadableCategories,
  visibleCategories,
} from './document-rules';

function file(name: string, size: number, type: string): Pick<File, 'name' | 'size' | 'type'> {
  return { name, size, type };
}

describe('refusalOf', () => {
  it('accepts JPEG, PNG and PDF up to the largest size', () => {
    expect(refusalOf(file('radiografia.jpg', 1024, 'image/jpeg'))).toBeNull();
    expect(refusalOf(file('foto.png', 1024, 'image/png'))).toBeNull();
    expect(refusalOf(file('informe.pdf', MAX_UPLOAD_BYTES, 'application/pdf'))).toBeNull();
  });

  it('refuses a file larger than the backend accepts, or an empty one', () => {
    expect(refusalOf(file('grande.pdf', MAX_UPLOAD_BYTES + 1, 'application/pdf'))).toBe('tooLarge');
    expect(refusalOf(file('vacio.pdf', 0, 'application/pdf'))).toBe('empty');
  });

  it('refuses any other type', () => {
    expect(refusalOf(file('nota.txt', 10, 'text/plain'))).toBe('type');
    expect(refusalOf(file('foto.gif', 10, 'image/gif'))).toBe('type');
    expect(refusalOf(file('pagina.html', 10, 'text/html'))).toBe('type');
  });

  it('reads the extension when the browser reports no type', () => {
    expect(refusalOf(file('RADIOGRAFIA.JPEG', 10, ''))).toBeNull();
    expect(refusalOf(file('programa.exe', 10, ''))).toBe('type');
  });

  it('refuses a name longer than the backend keeps', () => {
    expect(refusalOf(file(`${'a'.repeat(252)}.pdf`, 10, 'application/pdf'))).toBe('name');
  });

  it('offers the same types to the file picker', () => {
    expect(ACCEPT_ATTRIBUTE.split(',')).toEqual([
      'image/jpeg',
      'image/png',
      'application/pdf',
      '.jpg',
      '.jpeg',
      '.png',
      '.pdf',
    ]);
  });
});

describe('categories by role', () => {
  it('shows the clinical categories only to ODONTOLOGO and HIGIENISTA', () => {
    expect(visibleCategories(['ODONTOLOGO'])).toContain('RADIOGRAPH');
    expect(visibleCategories(['HIGIENISTA'])).toContain('PHOTO');
    for (const role of ['ADMIN_CLINICA', 'RECEPCION', 'FACTURACION'] as const) {
      expect(visibleCategories([role])).toEqual(['CONSENT', 'QUOTE']);
    }
  });

  it('lets FACTURACION upload nothing, and the other non-clinical roles the administrative ones', () => {
    expect(uploadableCategories(['FACTURACION'])).toEqual([]);
    expect(uploadableCategories(['RECEPCION'])).toEqual(['CONSENT', 'QUOTE']);
    expect(uploadableCategories(['ADMIN_CLINICA'])).toEqual(['CONSENT', 'QUOTE']);
    expect(uploadableCategories(['FACTURACION', 'ODONTOLOGO'])).toHaveLength(6);
  });
});
