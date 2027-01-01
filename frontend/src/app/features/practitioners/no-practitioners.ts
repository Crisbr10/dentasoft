import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { ActiveClinic } from '../../core/clinic/active-clinic';
import { EmptyState } from '../../shared/layout/empty-state';

/**
 * What the agenda and the weekly schedules show in a clinic with no active practitioners
 * (M00-T28): what is missing, and where to add it. Only ADMIN_CLINICA can, so the others read whom
 * to ask; the backend decides, this only avoids a link that leads nowhere.
 */
@Component({
  selector: 'app-no-practitioners',
  imports: [EmptyState, MatButtonModule, RouterLink, TranslocoPipe],
  template: `
    <app-empty-state [messageKey]="messageKey()">
      @if (canAdd()) {
        <a mat-flat-button routerLink="/configuracion/profesionales">{{
          'practitioners.none.add' | transloco
        }}</a>
      } @else {
        <p class="no-practitioners__ask">{{ 'practitioners.none.ask' | transloco }}</p>
      }
    </app-empty-state>
  `,
  styles: `
    .no-practitioners__ask {
      margin: 0;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class NoPractitioners {
  private readonly clinic = inject(ActiveClinic);

  /** What cannot be shown without practitioners, as a translation key. */
  readonly messageKey = input.required<string>();

  protected readonly canAdd = computed(() => this.clinic.roles().includes('ADMIN_CLINICA'));
}
