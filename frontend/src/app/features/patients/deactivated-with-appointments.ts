import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { countDeactivatedPatientsWithAppointments } from '../../api/fn/deactivated-patients-controller/count-deactivated-patients-with-appointments';
import { listDeactivatedPatientsWithAppointments } from '../../api/fn/deactivated-patients-controller/list-deactivated-patients-with-appointments';
import { PagedModelDeactivatedPatientSummary } from '../../api/models/paged-model-deactivated-patient-summary';
import { Alert } from '../../shared/layout/alert';

export const LEFT_PAGE_SIZE = 10;

/**
 * Tells an administrator that deactivated patients still have appointments to come (M04-T10): each
 * one is resolved in their record. It only asks for the number. Who they are is personal data, and
 * reading it is recorded: it is asked for when the administrator opens the list, and not before.
 */
@Component({
  selector: 'app-deactivated-with-appointments',
  imports: [Alert, MatButtonModule, MatPaginatorModule, RouterLink, TranslocoPipe],
  templateUrl: './deactivated-with-appointments.html',
  styleUrl: './deactivated-with-appointments.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DeactivatedWithAppointments implements OnInit {
  private readonly api = inject(Api);

  protected readonly pageSize = LEFT_PAGE_SIZE;
  protected readonly total = signal(0);
  protected readonly countFailed = signal(false);
  protected readonly opened = signal(false);
  protected readonly loading = signal(false);
  protected readonly listFailed = signal(false);
  protected readonly page = signal<PagedModelDeactivatedPatientSummary | null>(null);
  /** Whether the list was ever opened. */
  private readonly used = signal(false);
  /** Once used, the notice stays even if nobody is left: its button may have the focus. */
  protected readonly shown = computed(() => this.total() > 0 || this.used());

  /** The page asked for last, so a retry asks for the same one. */
  private pageIndex = 0;
  /** How many pages were asked for: only the last answer is shown. */
  private lastLoad = 0;

  ngOnInit(): void {
    void this.count();
  }

  protected async count(): Promise<void> {
    this.countFailed.set(false);
    try {
      const { total } = await this.api.invoke(countDeactivatedPatientsWithAppointments, {});
      this.total.set(total ?? 0);
    } catch {
      this.countFailed.set(true);
    }
  }

  protected toggle(): void {
    this.opened.update((opened) => !opened);
    if (this.opened()) {
      this.used.set(true);
      void this.load(0);
    } else {
      // Closed is closed: an answer still on its way is not kept.
      this.lastLoad++;
      this.page.set(null);
    }
  }

  protected changePage(event: PageEvent): void {
    void this.load(event.pageIndex);
  }

  protected retry(): void {
    void this.load(this.pageIndex);
  }

  private async load(pageIndex: number): Promise<void> {
    const ticket = ++this.lastLoad;
    this.pageIndex = pageIndex;
    this.loading.set(true);
    this.listFailed.set(false);
    try {
      const page = await this.api.invoke(listDeactivatedPatientsWithAppointments, {
        pageable: { page: pageIndex, size: LEFT_PAGE_SIZE },
      });
      if (ticket !== this.lastLoad) {
        return;
      }
      const total = page.page?.totalElements ?? 0;
      if (page.content?.length === 0 && total > 0 && pageIndex > 0) {
        // Patients were resolved meanwhile, and this page no longer exists: the last one does.
        return await this.load(Math.min(pageIndex, page.page?.totalPages ?? 1) - 1);
      }
      this.page.set(page);
      this.total.set(total);
    } catch {
      if (ticket === this.lastLoad) {
        this.page.set(null);
        this.listFailed.set(true);
      }
    } finally {
      if (ticket === this.lastLoad) {
        this.loading.set(false);
      }
    }
  }
}
