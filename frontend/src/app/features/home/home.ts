import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  linkedSignal,
  untracked,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { steps } from '../../api/fn/clinic-setup-controller/steps';
import { StepState } from '../../api/models/step-state';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { UserPreferences } from '../../core/preferences/user-preferences';
import { Alert } from '../../shared/layout/alert';
import { focusTitle } from '../../shared/layout/arrival';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { SetupList } from './setup-list';
import { Shortcuts } from './shortcuts';

/**
 * `list`: the setup of the clinic, with something pending. Everything else shows the shortcuts:
 * `hidden`, with how to bring the list back, and `unknown`, with a notice. `loading` shows neither,
 * so nothing appears to go away a moment later.
 */
type View = 'loading' | 'list' | 'shortcuts' | 'hidden' | 'unknown';

/**
 * The home page (M00-T29). Whoever administers a clinic that is not running yet sees what it still
 * needs; everyone else, what they do most. What is done is asked each time the page opens, only
 * for ADMIN_CLINICA and only while they have not hidden the list.
 */
@Component({
  selector: 'app-home',
  imports: [
    Alert,
    MatButtonModule,
    MatIconModule,
    Page,
    PageHeader,
    SetupList,
    Shortcuts,
    TranslocoPipe,
  ],
  templateUrl: './home.html',
  styles: `
    .home__notice {
      margin: 0 0 var(--ds-space-2);
    }

    .home__show {
      margin-block-start: var(--ds-space-4);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Home {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly preferences = inject(UserPreferences);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  protected readonly roles = this.clinic.roles;
  private readonly admin = computed(() => this.roles().includes('ADMIN_CLINICA'));

  // All of it is about one clinic: changing to another starts again.
  /** What the backend answered: null while it has not, `failed` if it could not be read. */
  private readonly answer = this.ofClinic<readonly StepState[] | 'failed' | null>(null);
  /** Something the user pressed is on its way. */
  protected readonly busy = this.ofClinic(false);
  protected readonly saveFailed = this.ofClinic(false);
  /** They asked for the list and there is nothing left to do. */
  protected readonly allDone = this.ofClinic(false);

  /** The read on its way, so that two calls for the same clinic share it. */
  private reading: { clinicId: string; promise: Promise<void> } | null = null;

  protected readonly steps = computed(() => {
    const answer = this.answer();
    return answer === 'failed' ? null : answer;
  });

  protected readonly view = computed<View>(() => {
    if (!this.admin()) {
      return 'shortcuts';
    }
    const preferences = this.preferences.current();
    if (preferences?.setupHidden) {
      return 'hidden';
    }
    if (preferences === null) {
      return this.preferences.failed() ? 'unknown' : 'loading';
    }
    const answer = this.answer();
    if (answer === null) {
      // After a retry the page stays as it is until there is something new to show.
      return this.busy() ? 'unknown' : 'loading';
    }
    if (answer === 'failed') {
      return 'unknown';
    }
    const has = (state: StepState['state']) => answer.some((step) => step.state === state);
    return has('PENDING') ? 'list' : has('UNKNOWN') ? 'unknown' : 'shortcuts';
  });

  constructor() {
    effect(() => {
      const clinicId = this.clinic.id();
      const preferences = this.preferences.current();
      if (clinicId && this.admin() && preferences && !preferences.setupHidden) {
        untracked(() => {
          if (this.answer() === null) {
            void this.read(clinicId);
          }
        });
      }
    });
  }

  protected hide(): Promise<void> {
    return this.act(async () => {
      await this.preferences.hideSetup(true);
      return '.home__show';
    });
  }

  /** What is done is read first, so the list takes the place of the shortcuts in one go. */
  protected show(): Promise<void> {
    return this.act(async (clinicId) => {
      await this.read(clinicId);
      if (clinicId !== this.clinic.id()) {
        // The change would be saved in the clinic they are in now.
        return null;
      }
      await this.preferences.hideSetup(false);
      if (clinicId === this.clinic.id()) {
        this.allDone.set(this.view() === 'shortcuts');
      }
      return 'h2';
    });
  }

  protected retry(): Promise<void> {
    return this.act(async (clinicId) => {
      if (this.preferences.current() === null) {
        await this.preferences.reload();
      }
      if (this.preferences.current()?.setupHidden === false && clinicId === this.clinic.id()) {
        await this.read(clinicId);
      }
      // Still the same notice: the focus stays on its button.
      return this.view() === 'unknown' ? null : 'h2';
    });
  }

  /**
   * Runs what a button does, once at a time. The button may go away with it, so the focus goes to
   * the element `action` says, a title or another button.
   */
  private async act(action: (clinicId: string) => Promise<string | null>): Promise<void> {
    const clinicId = this.clinic.id();
    if (clinicId === null || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.saveFailed.set(false);
    this.allDone.set(false);
    try {
      const target = await action(clinicId);
      if (target && clinicId === this.clinic.id()) {
        afterNextRender(() => this.focus(target), { injector: this.injector });
      }
    } catch {
      if (clinicId === this.clinic.id()) {
        this.saveFailed.set(true);
      }
    } finally {
      if (clinicId === this.clinic.id()) {
        this.busy.set(false);
      }
    }
  }

  private focus(target: string): void {
    const element = this.host.nativeElement.querySelector<HTMLElement>(target);
    if (target === 'h2') {
      focusTitle(element);
    } else {
      element?.focus();
    }
  }

  private read(clinicId: string): Promise<void> {
    if (this.reading?.clinicId !== clinicId) {
      const promise = this.ask(clinicId).finally(() => {
        if (this.reading?.promise === promise) {
          this.reading = null;
        }
      });
      this.reading = { clinicId, promise };
    }
    return this.reading.promise;
  }

  /** An answer that arrives when the user is already in another clinic is not about it. */
  private async ask(clinicId: string): Promise<void> {
    let answer: readonly StepState[] | 'failed';
    try {
      answer = await this.api.invoke(steps);
    } catch {
      answer = 'failed';
    }
    if (clinicId === this.clinic.id()) {
      this.answer.set(answer);
    }
  }

  private ofClinic<T>(initial: T) {
    return linkedSignal<string | null, T>({
      source: this.clinic.id,
      computation: () => initial,
    });
  }
}
