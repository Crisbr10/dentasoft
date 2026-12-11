import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslocoPipe } from '@jsverse/transloco';

import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { ActionBar } from '../../shared/layout/action-bar';
import { Alert } from '../../shared/layout/alert';
import { FormSection } from '../../shared/layout/form-section';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { HEALTH_PATH, HealthResponse, HealthStatus, toHealthStatus } from './health';

/** Full keys, so they can be found in es.json and by key tooling. */
const STATUS_KEYS: Record<HealthStatus, string> = {
  checking: 'home.health.checking',
  up: 'home.health.up',
  down: 'home.health.down',
  unreachable: 'home.health.unreachable',
};

@Component({
  selector: 'app-home',
  imports: [
    ActionBar,
    Alert,
    FormSection,
    MatButtonModule,
    MatIconModule,
    Page,
    PageHeader,
    TranslocoPipe,
  ],
  templateUrl: './home.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Home {
  private readonly apiUrl = inject(RuntimeConfigStore).config.apiUrl;

  protected readonly health = httpResource<HealthResponse>(() => `${this.apiUrl}${HEALTH_PATH}`);

  // value() throws while the resource is in an error state, so read it only when it has one.
  protected readonly status = computed(() =>
    toHealthStatus(
      this.health.isLoading(),
      this.health.hasValue() ? this.health.value() : undefined,
      this.health.error(),
    ),
  );

  protected readonly statusKey = computed(() => STATUS_KEYS[this.status()]);

  protected retry(): void {
    this.health.reload();
  }
}
