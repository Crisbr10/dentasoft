import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { TranslocoPipe } from '@jsverse/transloco';
import { Subscription } from 'rxjs';

import { Api } from '../../api/api';
import { listDocuments } from '../../api/fn/patient-documents-controller/list-documents';
import { DocumentDetails } from '../../api/models/document-details';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { SaveFailure, toActionFailure } from '../../shared/forms/save-failure';
import { changesWhile, trackUnsaved } from '../../shared/forms/unsaved-changes';
import { UnsavedSection } from '../../shared/forms/unsaved-section';
import { Alert } from '../../shared/layout/alert';
import { EmptyState } from '../../shared/layout/empty-state';
import { ListToolbar } from '../../shared/layout/list-toolbar';
import { LoadState, failedState } from '../../shared/state/load-state';
import { onReturn } from '../../shared/state/on-return';
import { TabState } from '../../shared/state/tab-state';
import {
  ACCEPT_ATTRIBUTE,
  DocumentCategory,
  FileRefusal,
  MAX_UPLOAD_MEGABYTES,
  refusalOf,
  uploadableCategories,
  visibleCategories,
} from './document-rules';
import { DocumentLinks } from './document-links';
import { DocumentUploads } from './document-uploads';
import { openViewer } from './document-viewer';
import { nextScanCheck } from './scan-watch';

/** A file being uploaded, or that could not be. */
interface UploadItem {
  readonly id: number;
  /** The patient it was chosen for: never the one shown when its turn comes. */
  readonly patientId: string;
  readonly name: string;
  readonly percent: number;
  readonly refusal: FileRefusal | 'category' | null;
  readonly failure: SaveFailure | null;
}

const ALL = 'ALL';
type CategoryFilter = DocumentCategory | typeof ALL;

/**
 * The documents of a patient (M05-T05): the list, filtered by category, and the upload, by
 * dropping files or choosing them. A new document waits for the antivirus: the tab asks again
 * after a growing wait until every document is checked, and gives up after a few minutes with a
 * notice. A document that leaves the list while it waited did not pass the check, or someone
 * deactivated it; the tab says so without telling which (#250).
 *
 * Every member sees the administrative categories, and only the clinical roles the clinical ones,
 * as the backend lists them; the categories offered to upload follow the same rules. The backend
 * checks both again.
 */
@Component({
  selector: 'app-documents-tab',
  imports: [
    Alert,
    DatePipe,
    EmptyState,
    ListToolbar,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatProgressBarModule,
    MatSelectModule,
    TabState,
    TranslocoPipe,
  ],
  templateUrl: './documents-tab.html',
  styleUrl: './documents-tab.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DocumentsTab {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly uploads = inject(DocumentUploads);
  private readonly links = inject(DocumentLinks);
  private readonly dialog = inject(MatDialog);

  readonly patientId = input.required<string>();
  /**
   * Whether its tab is the one on the screen. Hidden, it only finishes the uploads it had: it does
   * not ask about the antivirus, and coming back reads the list again (#296).
   */
  readonly active = input(true);
  private readonly section = inject(UnsavedSection, { optional: true });

  protected readonly accept = ACCEPT_ATTRIBUTE;
  protected readonly maxMegabytes = MAX_UPLOAD_MEGABYTES;
  protected readonly all = ALL;

  protected readonly categories = computed(() => visibleCategories(this.clinic.roles()));
  protected readonly uploadCategories = computed(() => uploadableCategories(this.clinic.roles()));

  protected readonly state = signal<LoadState>('loading');
  protected readonly documents = signal<readonly DocumentDetails[]>([]);
  protected readonly category = signal<CategoryFilter>(ALL);
  protected readonly shown = computed(() => {
    const category = this.category();
    return category === ALL
      ? this.documents()
      : this.documents().filter((document) => document.category === category);
  });

  protected readonly uploadCategory = signal<DocumentCategory | null>(null);
  protected readonly dragging = signal(false);
  protected readonly items = signal<readonly UploadItem[]>([]);
  private nextItemId = 0;
  private queue: Promise<void> = Promise.resolve();
  private readonly running = new Set<Subscription>();

  /** Why the last download could not start. */
  protected readonly downloadFailure = signal<SaveFailure | null>(null);

  /** Names of the documents that left the list while they waited for the antivirus. */
  protected readonly unavailable = signal<readonly string[]>([]);
  /** The tab stopped asking, and some documents are still waiting. */
  protected readonly stillChecking = signal(false);
  private readonly pending = new Map<string, string>();
  private timer: ReturnType<typeof setTimeout> | null = null;
  /** Changes whenever the wait starts anew: a check that was asking by then is dropped. */
  private watch = 0;
  private attempt = 0;
  private waited = 0;
  private destroyed = false;
  /**
   * Changes with the patient: an upload waiting its turn, or an answer that arrives later, of the
   * patient shown before is dropped, so nothing of one patient reaches another's tab.
   */
  private generation = 0;

  constructor() {
    // Files waiting for their turn or being sent: leaving cancels them.
    trackUnsaved(
      changesWhile(() =>
        this.items().some((item) => item.refusal === null && item.failure === null),
      ),
    );
    effect(() => {
      if (!this.active()) {
        untracked(() => this.stopWatching());
      }
    });
    onReturn(this.active, () => void this.resume());
    effect(() => {
      this.patientId();
      untracked(() => {
        this.forgetPatient();
        void this.load();
      });
    });
    inject(DestroyRef).onDestroy(() => {
      this.destroyed = true;
      this.stopWatching();
      this.running.forEach((subscription) => subscription.unsubscribe());
    });
  }

  protected async load(): Promise<void> {
    this.stopWatching();
    this.state.set('loading');
    const generation = this.generation;
    try {
      const documents = await this.list();
      if (generation === this.generation) {
        this.show(documents);
        this.state.set('ready');
      }
    } catch (error) {
      if (generation === this.generation) {
        this.state.set(failedState(error));
      }
    }
  }

  protected filterBy(category: CategoryFilter): void {
    this.category.set(category);
  }

  /** Opens the viewer, which asks for its own URL. */
  protected view(document: DocumentDetails): void {
    openViewer(this.dialog, { patientId: this.patientId(), document });
  }

  /** Asks for a URL that saves the file, at the moment of the click, and hands it to the browser. */
  protected async download(document: DocumentDetails): Promise<void> {
    this.downloadFailure.set(null);
    const generation = this.generation;
    try {
      await this.links.download(this.patientId(), document);
    } catch (error) {
      // A late answer for the patient shown before never reaches this one's tab.
      if (generation === this.generation) {
        this.downloadFailure.set(toActionFailure(error));
      }
    }
  }

  protected onDragOver(event: DragEvent): void {
    // Without this, the browser opens the dropped file instead of handing it to the page.
    event.preventDefault();
    if (event.dataTransfer) {
      event.dataTransfer.dropEffect = 'copy';
    }
    this.dragging.set(true);
  }

  protected onDrop(event: DragEvent): void {
    event.preventDefault();
    this.dragging.set(false);
    this.add([...(event.dataTransfer?.files ?? [])]);
  }

  protected onPick(input: HTMLInputElement): void {
    this.add([...(input.files ?? [])]);
    // The same file can be chosen again after a refusal.
    input.value = '';
  }

  protected dismiss(item: UploadItem): void {
    this.items.update((items) => items.filter((other) => other.id !== item.id));
  }

  /** Checks each file and uploads the accepted ones, one after another. */
  private add(files: readonly File[]): void {
    const category = this.uploadCategory();
    const patientId = this.patientId();
    for (const file of files) {
      const refusal = category === null ? 'category' : refusalOf(file);
      const item: UploadItem = {
        id: this.nextItemId++,
        patientId,
        name: file.name,
        percent: 0,
        refusal,
        failure: null,
      };
      this.items.update((items) => [...items, item]);
      if (refusal === null && category !== null) {
        const generation = this.generation;
        this.queue = this.queue.then(() =>
          generation === this.generation ? this.send(item, category, file) : undefined,
        );
      }
    }
  }

  private send(item: UploadItem, category: DocumentCategory, file: File): Promise<void> {
    return new Promise<void>((resolve) => {
      if (this.destroyed) {
        resolve();
        return;
      }
      const subscription = this.uploads.upload(item.patientId, category, file).subscribe({
        next: (event) => {
          if (event.kind === 'progress') {
            this.change(item, { percent: event.percent });
          }
        },
        error: (error: unknown) => {
          this.running.delete(subscription);
          this.change(item, { failure: toActionFailure(error) });
          this.section?.needsAttention();
          resolve();
        },
        complete: () => {
          this.running.delete(subscription);
          this.dismiss(item);
          void this.refresh();
          resolve();
        },
      });
      this.running.add(subscription);
    });
  }

  private change(item: UploadItem, changes: Partial<UploadItem>): void {
    this.items.update((items) =>
      items.map((other) => (other.id === item.id ? { ...other, ...changes } : other)),
    );
  }

  /** Reads the list again after an upload, and starts waiting for its scan anew. */
  private async refresh(): Promise<void> {
    const generation = this.generation;
    try {
      const documents = await this.list();
      if (this.destroyed || generation !== this.generation) {
        return;
      }
      this.stopWatching();
      this.show(documents);
      this.state.set('ready');
    } catch {
      // The list stays as it was; the next upload or a reload reads it again.
    }
  }

  /** Back in the tab, which kept its uploads: the list is read again, and the wait goes on. */
  private async resume(): Promise<void> {
    const generation = this.generation;
    try {
      const documents = await this.list();
      if (!this.destroyed && generation === this.generation) {
        this.stopWatching();
        this.show(documents);
        this.state.set('ready');
      }
    } catch (error) {
      if (generation === this.generation) {
        this.state.set(failedState(error));
      }
    }
  }

  private list(): Promise<DocumentDetails[]> {
    return this.api.invoke(listDocuments, { patientId: this.patientId() });
  }

  /** Shows the list, notes which pending documents left it, and keeps waiting for the rest. */
  private show(documents: readonly DocumentDetails[]): void {
    const listed = new Set(documents.map((document) => document.id));
    const gone = [...this.pending].filter(([id]) => !listed.has(id)).map(([, name]) => name);
    if (gone.length > 0) {
      this.unavailable.update((names) => [...names, ...gone]);
    }
    this.pending.clear();
    for (const document of documents) {
      if (document.scanStatus === 'PENDING_SCAN' && document.id) {
        this.pending.set(document.id, document.originalName ?? '');
      }
    }
    this.documents.set(documents);
    if (this.pending.size === 0) {
      this.stopWatching();
      this.stillChecking.set(false);
    } else if (this.timer === null) {
      this.schedule();
    }
  }

  private schedule(): void {
    if (!this.active()) {
      return;
    }
    const delay = nextScanCheck(this.attempt, this.waited);
    if (delay === null) {
      this.timer = null;
      this.stillChecking.set(true);
      return;
    }
    this.stillChecking.set(false);
    const watch = this.watch;
    this.timer = setTimeout(() => void this.check(delay, watch), delay);
  }

  private async check(delay: number, watch: number): Promise<void> {
    this.attempt++;
    this.waited += delay;
    let documents: DocumentDetails[] | null = null;
    try {
      documents = await this.list();
    } catch {
      // A failed check counts as one: the next comes after a longer wait.
    }
    // A newer list (an upload, a reload, another patient) has started the wait anew meanwhile.
    if (this.destroyed || watch !== this.watch) {
      return;
    }
    this.timer = null;
    if (documents) {
      this.show(documents);
    }
    if (this.pending.size > 0 && this.timer === null) {
      this.schedule();
    }
  }

  /** Cancels everything of the patient shown so far: uploads, notices and the wait for scans. */
  private forgetPatient(): void {
    this.generation++;
    this.running.forEach((subscription) => subscription.unsubscribe());
    this.running.clear();
    this.queue = Promise.resolve();
    this.items.set([]);
    this.unavailable.set([]);
    this.downloadFailure.set(null);
    this.stillChecking.set(false);
    this.pending.clear();
    this.documents.set([]);
    this.stopWatching();
  }

  private stopWatching(): void {
    this.watch++;
    if (this.timer !== null) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    this.attempt = 0;
    this.waited = 0;
  }
}
