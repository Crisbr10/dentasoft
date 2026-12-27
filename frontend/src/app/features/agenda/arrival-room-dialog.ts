import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatSelectModule } from '@angular/material/select';
import { TranslocoPipe } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';

import { LocationDetails } from '../../api/models/location-details';
import { ControlError } from '../../shared/forms/control-error';
import { NO_ROOM } from './agenda-grid';

/** The room chosen; without an id, none. */
export interface ChosenRoom {
  readonly id: string | null;
}

/**
 * The patient of a missed appointment has come and its room has another one by now: nothing lets two
 * share a room, so it takes another or goes on without any (M06-T05).
 */
@Component({
  selector: 'app-arrival-room-dialog',
  imports: [
    ControlError,
    MatButtonModule,
    MatDialogModule,
    MatFormFieldModule,
    MatSelectModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  template: `
    <h2 mat-dialog-title>{{ 'agenda.arrivalRoom.title' | transloco }}</h2>
    <mat-dialog-content>
      <p>{{ 'agenda.arrivalRoom.message' | transloco }}</p>
      <mat-form-field class="arrival-room__field">
        <mat-label>{{ 'agenda.arrivalRoom.room' | transloco }}</mat-label>
        <mat-select required [formControl]="room">
          <mat-option [value]="none">{{ 'agenda.noRoom' | transloco }}</mat-option>
          @for (option of rooms; track option.id) {
            <mat-option [value]="option.id">{{ option.name }}</mat-option>
          }
        </mat-select>
        <mat-error><app-control-error [control]="room" /></mat-error>
      </mat-form-field>
    </mat-dialog-content>
    <mat-dialog-actions [align]="'end'">
      <button mat-stroked-button type="button" cdkFocusInitial [mat-dialog-close]="undefined">
        {{ 'agenda.arrivalRoom.back' | transloco }}
      </button>
      <button mat-flat-button type="button" (click)="confirm()">
        {{ 'agenda.arrivalRoom.confirm' | transloco }}
      </button>
    </mat-dialog-actions>
  `,
  styles: `
    .arrival-room__field {
      inline-size: 100%;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ArrivalRoomDialog {
  private readonly ref = inject<MatDialogRef<ArrivalRoomDialog, ChosenRoom>>(MatDialogRef);

  protected readonly rooms = inject<readonly LocationDetails[]>(MAT_DIALOG_DATA);
  protected readonly none = NO_ROOM;
  protected readonly room = new FormControl<string | null>(null, {
    validators: Validators.required,
  });

  protected confirm(): void {
    const { value } = this.room;
    if (value === null) {
      this.room.markAsTouched();
      return;
    }
    this.ref.close({ id: value === NO_ROOM ? null : value });
  }
}

/** Resolves to the room chosen, or to null if the user does not go on. */
export async function askRoom(
  dialog: MatDialog,
  rooms: readonly LocationDetails[],
): Promise<ChosenRoom | null> {
  const ref = dialog.open<ArrivalRoomDialog, readonly LocationDetails[], ChosenRoom>(
    ArrivalRoomDialog,
    { data: rooms, role: 'alertdialog' },
  );
  return (await firstValueFrom(ref.afterClosed())) ?? null;
}
