import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import {
  NavigationCancel,
  NavigationEnd,
  NavigationError,
  Router,
  RouterLink,
} from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { Alert } from '../../shared/layout/alert';
import { LostSave, PageExit } from '../leaving/page-exit';

/**
 * The saves that failed once the user had left their page (#296), above whatever screen they are
 * on, until they dismiss them or open that page again. They never say whose data it was: only that
 * something was not saved, and the way back.
 */
@Component({
  selector: 'app-lost-saves',
  imports: [Alert, MatButtonModule, RouterLink, TranslocoPipe],
  template: `
    <app-alert kind="error">
      @for (save of exit.lost(); track save.id) {
        <div class="lost-save">
          <p class="lost-save__text">
            {{ 'layout.lostSaves.' + save.subject + '.' + save.outcome | transloco }}
            @if (save.otherClinic) {
              {{ 'layout.lostSaves.otherClinic' | transloco }}
            }
          </p>
          @if (save.link) {
            <a mat-button [routerLink]="save.link" (click)="open(save)">{{
              'layout.lostSaves.open' | transloco
            }}</a>
          }
          <button mat-button type="button" (click)="exit.dismiss(save.id)">
            {{ 'layout.lostSaves.dismiss' | transloco }}
          </button>
        </div>
      }
    </app-alert>
  `,
  host: { '[class.lost-saves--some]': 'exit.lost().length > 0' },
  styles: `
    :host {
      display: block;
    }

    :host(.lost-saves--some) {
      margin-block-end: var(--ds-space-4);
    }

    .lost-save {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--ds-space-2);
    }

    .lost-save__text {
      flex: 1 1 auto;
      margin: 0;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LostSaves {
  protected readonly exit = inject(PageExit);
  /** The one whose page the user has asked for: it goes once that page is open, not before. */
  private opening: LostSave | null = null;

  private readonly router = inject(Router);

  constructor() {
    this.router.events.pipe(takeUntilDestroyed()).subscribe((event) => {
      if (event instanceof NavigationEnd) {
        if (this.opening?.link === event.url) {
          this.exit.dismiss(this.opening.id);
        }
        this.opening = null;
      } else if (event instanceof NavigationCancel || event instanceof NavigationError) {
        this.opening = null;
      }
    });
  }

  protected open(save: LostSave): void {
    if (this.router.url === save.link) {
      // Already on that page: the link goes nowhere.
      this.exit.dismiss(save.id);
    } else {
      this.opening = save;
    }
  }
}
