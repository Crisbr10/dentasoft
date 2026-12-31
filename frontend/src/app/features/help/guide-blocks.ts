import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { Alert } from '../../shared/layout/alert';
import { GuideCapture } from './guide-capture';
import { GuideBlock } from './guide-model';
import { GuideText } from './guide-text';

/** Draws the blocks of a guide, one element per kind: never HTML that comes from a file. */
@Component({
  selector: 'app-guide-blocks',
  imports: [Alert, GuideCapture, GuideText],
  templateUrl: './guide-blocks.html',
  styleUrl: './guide-blocks.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GuideBlocks {
  readonly blocks = input.required<readonly GuideBlock[]>();
}
