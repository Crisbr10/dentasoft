import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  OnInit,
  afterNextRender,
  effect,
  inject,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatChipsModule } from '@angular/material/chips';
import { MatIconModule } from '@angular/material/icon';
import { MatListModule } from '@angular/material/list';
import { Router, RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { withoutClinics } from '../../core/auth/guards';
import { PLATFORM_ROUTE } from '../../core/auth/routes';
import { Session } from '../../core/auth/session';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { Alert } from '../../shared/layout/alert';
import { EmptyState } from '../../shared/layout/empty-state';
import { FormSection } from '../../shared/layout/form-section';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';

type LoadState = 'loading' | 'ready' | 'error';

/**
 * Chooses the clinic to work in: suspended clinics are shown but cannot be chosen, and pending
 * invitations can be accepted here. Choosing another clinic starts again from the home page,
 * so every page reads the data of the new clinic.
 */
@Component({
  selector: 'app-clinic-selector',
  imports: [
    Alert,
    EmptyState,
    FormSection,
    MatButtonModule,
    MatChipsModule,
    MatIconModule,
    MatListModule,
    Page,
    PageHeader,
    RouterLink,
    TranslocoPipe,
  ],
  templateUrl: './clinic-selector.html',
  styleUrl: './clinic-selector.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ClinicSelector implements OnInit {
  protected readonly clinic = inject(ActiveClinic);
  private readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  protected readonly state = signal<LoadState>('loading');
  /** The invitation being accepted, and the one that could not be. */
  protected readonly accepting = signal<string | null>(null);
  protected readonly acceptFailed = signal<string | null>(null);

  constructor() {
    // The invitation is gone with its button: the focus goes to the way into its clinic. Not from
    // `accept`: the first clinic of a user starts the content of the shell again, this page too.
    effect(() => {
      const joined = this.clinic.joined();
      if (joined === null || this.state() !== 'ready') {
        return;
      }
      afterNextRender(
        () => {
          this.host.nativeElement
            .querySelector<HTMLElement>(`[data-clinic="${joined}"] :is(a, button)`)
            ?.focus();
          this.clinic.joined.set(null);
        },
        { injector: this.injector },
      );
    });
  }

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    try {
      await this.clinic.load();
    } catch {
      this.state.set('error');
      return;
    }
    // If the token cannot be read, the page shows the notice instead of loading for ever.
    const platformAdmin = await this.session.checkPlatformAdmin().catch(() => false);
    if (withoutClinics(this.clinic) && platformAdmin) {
      await this.router.navigateByUrl(PLATFORM_ROUTE);
      return;
    }
    this.state.set('ready');
  }

  protected async choose(clinicId: string | undefined): Promise<void> {
    if (clinicId && this.clinic.select(clinicId)) {
      await this.router.navigateByUrl('/');
    }
  }

  protected async accept(invitationId: string | undefined): Promise<void> {
    if (!invitationId) {
      return;
    }
    this.accepting.set(invitationId);
    this.acceptFailed.set(null);
    try {
      await this.clinic.accept(invitationId);
    } catch {
      this.acceptFailed.set(invitationId);
    } finally {
      this.accepting.set(null);
    }
  }
}
