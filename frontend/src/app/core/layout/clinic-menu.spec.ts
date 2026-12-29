import { OverlayContainer } from '@angular/cdk/overlay';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { Router, provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ActiveClinic } from '../clinic/active-clinic';
import { PageExit } from '../leaving/page-exit';
import { ClinicMenu } from './clinic-menu';

interface TestClinic {
  clinicId: string;
  name: string;
  suspended?: boolean;
}

const NORTE: TestClinic = { clinicId: 'a', name: 'Clínica Norte' };
const SUR: TestClinic = { clinicId: 'b', name: 'Clínica Sur' };
const CERRADA: TestClinic = { clinicId: 'c', name: 'Clínica Cerrada', suspended: true };

describe('ClinicMenu', () => {
  let clinics: ReturnType<typeof signal<TestClinic[]>>;
  let invitations: ReturnType<typeof signal<unknown[]>>;
  let selectedId: ReturnType<typeof signal<string | null>>;
  let select: ReturnType<typeof vi.fn>;
  let navigateByUrl: ReturnType<typeof vi.spyOn>;
  let fixture: ComponentFixture<ClinicMenu>;

  beforeEach(() => {
    clinics = signal([NORTE, SUR]);
    invitations = signal<unknown[]>([]);
    selectedId = signal<string | null>('a');
    select = vi.fn(() => true);
    const selectable = () => clinics().filter((clinic) => !clinic.suspended);
    TestBed.configureTestingModule({
      imports: [ClinicMenu, translocoTesting(), MatIconTestingModule],
      providers: [
        provideRouter([]),
        {
          provide: ActiveClinic,
          useValue: {
            clinics,
            invitations,
            selectable,
            id: selectedId,
            current: () => selectable().find((clinic) => clinic.clinicId === selectedId()) ?? null,
            select,
          },
        },
      ],
    });
    navigateByUrl = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
  });

  async function render(): Promise<HTMLElement> {
    fixture = TestBed.createComponent(ClinicMenu);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  function overlay(): HTMLElement {
    return TestBed.inject(OverlayContainer).getContainerElement();
  }

  async function open(root: HTMLElement): Promise<HTMLElement[]> {
    root.querySelector('button')?.click();
    await fixture.whenStable();
    return [...overlay().querySelectorAll<HTMLElement>('[role^=menuitem]')];
  }

  describe('with several clinics', () => {
    it('is a button with the name of the active clinic that opens a menu', async () => {
      const root = await render();
      const button = root.querySelector('button');

      expect(button?.textContent).toContain('Clínica Norte');
      expect(button?.getAttribute('aria-label')).toBe(
        es.layout.clinic.switch.replace('{{ name }}', 'Clínica Norte'),
      );
      expect(button?.getAttribute('aria-haspopup')).toBe('menu');
      expect(button?.getAttribute('aria-expanded')).toBe('false');
    });

    it('lists the clinics that can be chosen, marks the active one and leads to /clinica', async () => {
      clinics.set([NORTE, SUR, CERRADA]);
      const items = await open(await render());

      expect(items.map((item) => item.textContent?.trim())).toEqual([
        'Clínica Norte',
        'Clínica Sur',
        es.layout.clinic.list,
      ]);
      expect(items.map((item) => item.getAttribute('aria-checked'))).toEqual([
        'true',
        'false',
        null,
      ]);
      expect(items[2].getAttribute('href')).toBe('/clinica');
    });

    it('works in the clinic chosen and starts again from the home page', async () => {
      const items = await open(await render());

      items[1].click();
      await fixture.whenStable();

      expect(select).toHaveBeenCalledWith('b');
      expect(navigateByUrl).toHaveBeenCalledWith('/');
    });

    it('stays in the clinic if the user prefers not to lose what is unsaved', async () => {
      vi.spyOn(TestBed.inject(PageExit), 'mayLeave').mockResolvedValue(false);
      const items = await open(await render());

      items[1].click();
      await fixture.whenStable();

      expect(select).not.toHaveBeenCalled();
      expect(navigateByUrl).not.toHaveBeenCalled();
    });

    it('does nothing when the active clinic is chosen again', async () => {
      const items = await open(await render());

      items[0].click();
      await fixture.whenStable();

      expect(select).not.toHaveBeenCalled();
      expect(navigateByUrl).not.toHaveBeenCalled();
    });

    it('does not move when ActiveClinic refuses the clinic', async () => {
      select.mockReturnValue(false);
      const items = await open(await render());

      items[1].click();
      await fixture.whenStable();

      expect(navigateByUrl).not.toHaveBeenCalled();
    });

    it('asks to choose a clinic while none is active', async () => {
      selectedId.set(null);
      const button = (await render()).querySelector('button');

      expect(button?.textContent).toContain(es.layout.clinic.choose);
      expect(button?.getAttribute('aria-label')).toBeNull();
    });
  });

  describe('with a single clinic', () => {
    beforeEach(() => clinics.set([NORTE]));

    it('is a button that leads to /clinica, with no menu', async () => {
      const root = await render();
      const button = root.querySelector('button');

      expect(button?.textContent).toContain('Clínica Norte');
      expect(button?.getAttribute('aria-haspopup')).toBeNull();
      expect(button?.getAttribute('aria-label')).toBe(
        es.layout.clinic.open.replace('{{ name }}', 'Clínica Norte'),
      );

      button?.click();
      await fixture.whenStable();

      expect(navigateByUrl).toHaveBeenCalledWith('/clinica');
      expect(overlay().querySelector('[role^=menuitem]')).toBeNull();
    });

    it('leads to /clinica too when the other clinics are suspended, as there is nothing to switch to', async () => {
      clinics.set([NORTE, CERRADA]);
      const root = await render();
      const button = root.querySelector('button');

      expect(button?.getAttribute('aria-haspopup')).toBeNull();
      button?.click();
      await fixture.whenStable();

      expect(navigateByUrl).toHaveBeenCalledWith('/clinica');
      expect(overlay().querySelector('[role^=menuitem]')).toBeNull();
    });

    it('still leads to /clinica when the user has pending invitations', async () => {
      invitations.set([{ id: 'i1' }]);
      const root = await render();

      root.querySelector('button')?.click();
      await fixture.whenStable();

      expect(navigateByUrl).toHaveBeenCalledWith('/clinica');
    });
  });

  describe('without clinics', () => {
    beforeEach(() => {
      clinics.set([]);
      selectedId.set(null);
    });

    it('shows nothing to a user with no clinic and no invitation, such as a platform administrator', async () => {
      expect((await render()).querySelector('button')).toBeNull();
    });

    it('offers to choose when the user has only an invitation', async () => {
      invitations.set([{ id: 'i1' }]);
      const button = (await render()).querySelector('button');

      expect(button?.textContent).toContain(es.layout.clinic.choose);
      button?.click();
      await fixture.whenStable();
      expect(navigateByUrl).toHaveBeenCalledWith('/clinica');
    });
  });
});
