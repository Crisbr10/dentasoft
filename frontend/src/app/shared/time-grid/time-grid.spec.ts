import { LiveAnnouncer } from '@angular/cdk/a11y';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoService } from '@jsverse/transloco';

import { es, translocoTesting } from '../../../testing/i18n';
import { TimeGrid, TimeGridColumn, TimeGridItem, TimeGridMove } from './time-grid';

const DATE = '2027-01-12';
const COLUMNS: TimeGridColumn[] = [
  { id: 'a', name: 'Columna Uno', date: DATE, color: '#2563EB' },
  { id: 'b', name: 'Columna Dos', date: DATE },
  { id: 'c', name: 'Columna Tres', date: DATE },
];

/** 12 January 2027 in Madrid, an hour ahead of UTC. */
const madrid = (time: string) => new Date(`${DATE}T${time}:00+01:00`);

function item(id: string, columnId: string, start: string, end: string): TimeGridItem {
  return { id, columnId, start: madrid(start), end: madrid(end), title: `Elemento ${id}` };
}

const ITEMS: TimeGridItem[] = [
  { ...item('1', 'a', '09:00', '09:30'), detail: 'Detalle uno', color: '#DB2777' },
  item('2', 'a', '10:00', '11:00'),
  item('3', 'c', '10:15', '10:45'),
];

describe('TimeGrid', () => {
  let fixture: ComponentFixture<TimeGrid>;
  let moves: TimeGridMove[];
  let opened: string[];
  let said: string[];

  beforeEach(() => {
    moves = [];
    opened = [];
    said = [];
    TestBed.configureTestingModule({ imports: [TimeGrid, translocoTesting()] });
    vi.spyOn(TestBed.inject(LiveAnnouncer), 'announce').mockImplementation((text) => {
      said.push(String(text));
      return Promise.resolve();
    });
    // jsdom has no layout.
    Element.prototype.scrollIntoView = vi.fn();
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    fixture.nativeElement.remove();
    Reflect.deleteProperty(Element.prototype, 'scrollIntoView');
  });

  async function show(inputs: Record<string, unknown> = {}): Promise<void> {
    fixture = TestBed.createComponent(TimeGrid);
    const all = {
      label: 'Rejilla de prueba',
      timeZone: 'Europe/Madrid',
      columns: COLUMNS,
      items: ITEMS,
      ...inputs,
    };
    for (const [name, value] of Object.entries(all)) {
      fixture.componentRef.setInput(name, value);
    }
    fixture.componentInstance.moved.subscribe((move) => moves.push(move));
    fixture.componentInstance.opened.subscribe((id) => opened.push(id));
    document.body.append(fixture.nativeElement);
    await fixture.whenStable();
  }

  const root = () => fixture.nativeElement as HTMLElement;
  const button = (id: string) => root().querySelector<HTMLElement>(`[data-item="${id}"]`)!;
  const slot = (id: string) => button(id).parentElement as HTMLElement;
  const target = () => root().querySelector<HTMLElement>('.time-grid__target');
  const texts = (selector: string) =>
    [...root().querySelectorAll(selector)].map((element) =>
      element.textContent?.replace(/\s+/g, ' ').trim(),
    );

  /** Presses and lets go of a key on what has the focus; says whether the browser was stopped. */
  async function key(name: string, init: KeyboardEventInit = {}): Promise<boolean> {
    const event = new KeyboardEvent('keydown', {
      key: name,
      bubbles: true,
      cancelable: true,
      ...init,
    });
    document.activeElement!.dispatchEvent(event);
    await fixture.whenStable();
    return event.defaultPrevented;
  }

  async function keys(...names: string[]): Promise<void> {
    for (const name of names) {
      await key(name);
    }
  }

  it('takes the focus back to an item drawn anew, and never from something else', async () => {
    await show();
    button('1').focus();
    fixture.componentRef.setInput('items', [{ ...ITEMS[0], columnId: 'b' }, ...ITEMS.slice(1)]);
    fixture.componentInstance.focusItem('1');
    await fixture.whenStable();
    expect(document.activeElement).toBe(button('1'));

    button('2').focus();
    fixture.componentInstance.focusItem('3');
    await fixture.whenStable();
    expect(document.activeElement).toBe(button('2'));
  });

  describe('what it shows', () => {
    it('draws each item in its column, at its time and with its length', async () => {
      await show();

      expect(texts('.time-grid__name')).toEqual(['Columna Uno', 'Columna Dos', 'Columna Tres']);
      const lists = [...root().querySelectorAll('ul')];
      expect(lists.map((list) => list.querySelectorAll('button').length)).toEqual([2, 0, 1]);
      // Two pixels a minute from 08:00.
      expect(slot('1').style.insetBlockStart).toBe('120px');
      expect(slot('1').style.blockSize).toBe('60px');
      expect(slot('2').style.insetBlockStart).toBe('240px');
      expect(texts('.time-grid__hour').at(0)).toBe('08:00');
      expect(texts('.time-grid__hour').at(-1)).toBe('19:00');
    });

    it('names each item with its visible text first, then the end and the column', async () => {
      await show();

      expect(button('1').textContent?.replace(/\s+/g, ' ').trim()).toBe(
        '09:00 Elemento 1 Detalle uno hasta las 09:30, Columna Uno',
      );
      expect(button('1').hasAttribute('aria-label')).toBe(false);
      const list = button('1').closest('ul')!;
      expect(
        root().querySelector(`#${list.getAttribute('aria-labelledby')}`)?.textContent,
      ).toContain('Columna Uno');
    });

    it('shows more hours when an item needs them, so none is hidden', async () => {
      await show({
        items: [item('early', 'a', '07:10', '07:40'), item('late', 'b', '20:30', '21:15')],
      });

      expect(texts('.time-grid__hour').at(0)).toBe('07:00');
      expect(texts('.time-grid__hour').at(-1)).toBe('21:00');
    });

    it('puts side by side the items that overlap, and very short ones never below 24 px', async () => {
      await show({
        items: [
          item('x', 'a', '09:00', '10:00'),
          item('y', 'a', '09:30', '10:30'),
          item('z', 'b', '09:00', '09:05'),
        ],
      });

      expect(slot('x').style.inlineSize).toBe('50%');
      expect(slot('y').style.insetInlineStart).toBe('50%');
      expect(slot('z').style.blockSize).toBe('24px');
      expect(slot('z').style.inlineSize).toBe('100%');
    });

    it('is the time of the clinic, not of the browser', async () => {
      await show({ timeZone: 'Atlantic/Canary' });

      expect(texts('.time-grid__time')[0]).toBe('08:00');
    });

    it('leaves out the items of a column that is not there', async () => {
      await show({ items: [...ITEMS, item('4', 'gone', '09:00', '10:00')] });

      expect(root().querySelectorAll('button')).toHaveLength(3);
    });

    it('can be scrolled with the keyboard also when it is empty', async () => {
      await show({ items: [] });
      expect(root().querySelector('[role="region"]')?.getAttribute('tabindex')).toBe('0');

      fixture.componentRef.setInput('items', ITEMS);
      await fixture.whenStable();
      expect(root().querySelector('[role="region"]')?.getAttribute('tabindex')).toBe('-1');
    });
  });

  describe('going around with the keyboard', () => {
    it('has a single tab stop, which follows the focus', async () => {
      await show();
      const stops = () =>
        [...root().querySelectorAll<HTMLElement>('button[tabindex="0"]')].map(
          (element) => element.dataset['item'],
        );
      expect(stops()).toEqual(['1']);

      button('1').focus();
      await key('ArrowDown');
      expect(document.activeElement).toBe(button('2'));
      expect(stops()).toEqual(['2']);

      fixture.componentRef.setInput('items', [ITEMS[0], ITEMS[2]]);
      await fixture.whenStable();
      expect(stops()).toEqual(['1']);
    });

    it('goes to the closest item of the next column with any, and to both ends', async () => {
      await show();
      button('2').focus();

      await key('ArrowRight');
      expect(document.activeElement).toBe(button('3'));
      await key('ArrowLeft');
      expect(document.activeElement).toBe(button('2'));
      await key('Home');
      expect(document.activeElement).toBe(button('1'));
      await key('End');
      expect(document.activeElement).toBe(button('2'));
    });

    it('lets the browser scroll when there is nowhere to go, or with a modifier', async () => {
      await show();
      button('1').focus();

      expect(await key('ArrowUp')).toBe(false);
      expect(await key('ArrowDown', { ctrlKey: true })).toBe(false);
      expect(document.activeElement).toBe(button('1'));
    });

    it('opens an item with its click, which Enter and screen readers also make', async () => {
      await show();
      button('1').focus();

      expect(await key('Enter')).toBe(false);
      button('1').click();

      expect(opened).toEqual(['1']);
      expect(moves).toEqual([]);
    });
  });

  describe('moving with the keyboard', () => {
    it('changes the time and the column, and says each step', async () => {
      await show();
      button('1').focus();

      expect(await key(' ')).toBe(true);
      await keys('ArrowDown', 'ArrowDown', 'ArrowRight');
      expect(target()?.textContent?.replace(/\s+/g, ' ').trim()).toBe('09:10 Elemento 1');
      expect(target()?.style.insetBlockStart).toBe('140px');
      expect(moves).toEqual([]);
      await key('Enter');

      expect(moves).toEqual([
        { id: '1', columnId: 'b', start: madrid('09:10'), end: madrid('09:40') },
      ]);
      expect(target()).toBeNull();
      expect(opened).toEqual([]);
      expect(said).toEqual([
        es.timeGrid.announce.pickedUp.replace('{{title}}', 'Elemento 1'),
        '09:05, Columna Uno',
        '09:10, Columna Uno',
        '09:10, Columna Dos',
        'Elemento 1, a las 09:10, Columna Dos',
      ]);
    });

    it('goes an hour at a time with Shift', async () => {
      await show();
      button('1').focus();
      await key(' ');
      await key('ArrowDown', { shiftKey: true });
      await key(' ');

      expect(moves[0].start).toEqual(madrid('10:00'));
    });

    it('takes an item with an odd time to the next times of the step', async () => {
      await show({ items: [item('odd', 'a', '09:07', '09:20')] });
      button('odd').focus();

      await keys(' ', 'ArrowUp');
      expect(said.at(-1)).toBe('09:05, Columna Uno');
      await keys('Escape', ' ', 'ArrowDown');
      expect(said.at(-1)).toBe('09:10, Columna Uno');
      await keys('Escape', ' ', 'ArrowRight', 'Enter');
      expect(moves[0].start).toEqual(madrid('09:07'));
    });

    it('stops at the hours and columns shown', async () => {
      await show({ opensAt: 540, closesAt: 660 });
      button('1').focus();
      await keys(' ', 'ArrowUp', 'ArrowLeft');
      expect(said.at(-1)).toBe('09:00, Columna Uno');

      for (let hour = 0; hour < 3; hour++) {
        await key('ArrowDown', { shiftKey: true });
      }
      // It lasts half an hour, and the grid ends at 11:00.
      expect(said.at(-1)).toBe('10:30, Columna Uno');
    });

    it('leaves the item where it was with Escape, also at the same place or by leaving it', async () => {
      await show();
      button('1').focus();
      await keys(' ', 'ArrowDown', 'Escape');
      expect(target()).toBeNull();
      expect(said.at(-1)).toContain('Movimiento cancelado');
      expect(document.activeElement).toBe(button('1'));

      await keys(' ', 'Enter');
      expect(said.at(-1)).toBe('Elemento 1 se queda donde estaba.');

      await keys(' ', 'ArrowDown');
      button('3').focus();
      await fixture.whenStable();
      expect(target()).toBeNull();
      expect(moves).toEqual([]);
    });

    it('does not drop the item while the key that picked it up is held down', async () => {
      await show();
      button('1').focus();
      await key(' ');
      await key(' ', { repeat: true });

      expect(target()).not.toBeNull();
    });

    it('does not take the Space key as a click', async () => {
      await show();
      const up = new KeyboardEvent('keyup', { key: ' ', bubbles: true, cancelable: true });
      button('1').dispatchEvent(up);

      expect(up.defaultPrevented).toBe(true);
    });

    it('keeps the focus on the item once the screen moves it to another column', async () => {
      await show();
      button('1').focus();
      const before = button('1');
      await keys(' ', 'ArrowRight', 'Enter');

      fixture.componentRef.setInput('items', [{ ...ITEMS[0], columnId: 'b' }, ITEMS[1], ITEMS[2]]);
      await fixture.whenStable();

      expect(button('1')).not.toBe(before);
      expect(document.activeElement).toBe(button('1'));
    });

    it('does not take the focus back once the user has gone elsewhere', async () => {
      await show();
      button('1').focus();
      await keys(' ', 'ArrowRight', 'Enter');
      document.body.dispatchEvent(new Event('pointerdown', { bubbles: true }));
      button('1').blur();

      fixture.componentRef.setInput('items', [{ ...ITEMS[0], columnId: 'b' }, ITEMS[1], ITEMS[2]]);
      await fixture.whenStable();

      expect(document.activeElement).toBe(document.body);
    });

    it('draws the items it is given: without a change they stay where they were', async () => {
      await show();
      button('1').focus();
      await keys(' ', 'ArrowDown', 'Enter');

      expect(moves).toHaveLength(1);
      expect(slot('1').style.insetBlockStart).toBe('120px');
    });

    it('cancels when new data changes the item, and goes on when it changes others', async () => {
      await show();
      button('1').focus();
      await keys(' ', 'ArrowDown');

      fixture.componentRef.setInput('items', [{ ...ITEMS[0] }, ITEMS[2]]);
      await fixture.whenStable();
      expect(target()).not.toBeNull();

      fixture.componentRef.setInput('items', [item('1', 'a', '12:00', '12:30'), ITEMS[2]]);
      await fixture.whenStable();
      expect(target()).toBeNull();
      expect(moves).toEqual([]);
    });

    it.each([
      ['the grid is read-only', { readonly: true }],
      ['the item is fixed', { items: [{ ...ITEMS[0], fixed: true }] }],
    ])('does not pick an item up when %s', async (_case, inputs) => {
      await show(inputs);
      button('1').focus();

      expect(await key(' ')).toBe(false);
      expect(target()).toBeNull();
      expect(said).toEqual([]);
    });

    it('explains the keys, without the ones to move when nothing can be moved', async () => {
      await show();
      const help = () =>
        root()
          .querySelector(
            `#${root().querySelector('[role="application"]')!.getAttribute('aria-describedby')}`,
          )
          ?.textContent?.trim();
      expect(help()).toBe(es.timeGrid.help);

      fixture.componentRef.setInput('readonly', true);
      await fixture.whenStable();
      expect(help()).toBe(es.timeGrid.helpReadonly);
    });
  });

  describe('on the days the clock changes', () => {
    const inColumn = (id: string, start: string, end: string): TimeGridItem => ({
      id,
      columnId: 'd',
      start: new Date(start),
      end: new Date(end),
      title: `Elemento ${id}`,
    });

    it('jumps over the hour that March does not have, and keeps the real duration', async () => {
      await show({
        columns: [{ id: 'd', name: 'Domingo 28', date: '2027-03-28' }],
        items: [inColumn('m', '2027-03-28T01:45:00+01:00', '2027-03-28T03:15:00+02:00')],
        opensAt: 0,
        closesAt: 480,
        step: 15,
      });
      expect(root().querySelector('.time-grid__missing')).not.toBeNull();
      button('m').focus();

      await keys(' ', 'ArrowDown');
      expect(said.at(-1)).toBe('03:00, Domingo 28');
      await key('ArrowUp');
      expect(said.at(-1)).toBe('01:45, Domingo 28');
      await keys('ArrowDown', 'Enter');

      // It lasts half an hour, although the clock went from 01:45 to 03:15.
      expect(moves).toEqual([
        {
          id: 'm',
          columnId: 'd',
          start: new Date('2027-03-28T03:00:00+02:00'),
          end: new Date('2027-03-28T03:30:00+02:00'),
        },
      ]);
    });

    it('shows the two 02:00 of October and moves between them', async () => {
      await show({
        columns: [{ id: 'd', name: 'Domingo 31', date: '2027-10-31' }],
        items: [
          inColumn('first', '2027-10-31T02:30:00+02:00', '2027-10-31T02:45:00+02:00'),
          inColumn('second', '2027-10-31T02:30:00+01:00', '2027-10-31T02:45:00+01:00'),
        ],
        opensAt: 120,
        closesAt: 240,
      });
      expect(texts('.time-grid__hour')).toEqual(['02:00 (1.ª)', '02:00 (2.ª)', '03:00']);
      expect(texts('.time-grid__time')).toEqual(['02:30 (1.ª)', '02:30 (2.ª)']);
      expect(slot('second').style.insetBlockStart).toBe('180px');

      button('first').focus();
      await key(' ');
      await key('ArrowDown', { shiftKey: true });
      expect(said.at(-1)).toBe('02:30 (2.ª), Domingo 31');
      await key('Enter');

      expect(moves[0].start).toEqual(new Date('2027-10-31T02:30:00+01:00'));
      expect(moves[0].end).toEqual(new Date('2027-10-31T02:45:00+01:00'));
    });

    it('names the repeated hours also when the texts arrive after the grid', async () => {
      const transloco = TestBed.inject(TranslocoService);
      const translate = vi.spyOn(transloco, 'translate').mockImplementation((name) => name);
      await show({
        columns: [{ id: 'd', name: 'Domingo 31', date: '2027-10-31' }],
        items: [],
        opensAt: 120,
        closesAt: 180,
      });
      translate.mockRestore();
      fixture.componentRef.setInput('label', 'Otra');
      await fixture.whenStable();

      expect(texts('.time-grid__hour')).toEqual(['02:00 (1.ª)', '02:00 (2.ª)']);
    });

    it('keeps the time on the clock when an item goes to the day of the change', async () => {
      await show({
        columns: [
          { id: 'd', name: 'Sábado 30', date: '2027-10-30' },
          { id: 'e', name: 'Domingo 31', date: '2027-10-31' },
        ],
        items: [inColumn('s', '2027-10-30T09:00:00+02:00', '2027-10-30T09:30:00+02:00')],
      });
      button('s').focus();
      await keys(' ', 'ArrowRight', 'Enter');

      expect(said.at(-1)).toBe('Elemento s, a las 09:00, Domingo 31');
      expect(moves[0].start).toEqual(new Date('2027-10-31T09:00:00+01:00'));
    });
  });

  describe('dragging', () => {
    /** Where the grid is: a column of hours of 80 px and three columns of 200 px, in a box 400 px high. */
    const BOX = { left: 0, top: 100, width: 680, height: 400 };
    const HEAD = 40;
    let scroller: HTMLElement;

    /** Gives the grid a layout, which jsdom does not have. */
    async function showWithLayout(inputs: Record<string, unknown> = {}): Promise<void> {
      vi.useFakeTimers({
        toFake: ['setTimeout', 'clearTimeout', 'Date', 'requestAnimationFrame', 'performance'],
      });
      const shown = show(inputs);
      await vi.advanceTimersByTimeAsync(50);
      await shown;
      scroller = root().querySelector('.time-grid')!;
      const body = root().querySelector<HTMLElement>('.time-grid__body')!;
      const columns = [...root().querySelectorAll<HTMLElement>('.time-grid__column')];
      const height = parseFloat(body.style.blockSize);
      let scrolled = 0;
      Object.defineProperties(scroller, {
        scrollHeight: { value: height + HEAD },
        clientHeight: { value: BOX.height },
        scrollTop: {
          get: () => scrolled,
          set: (value: number) => {
            scrolled = Math.max(0, Math.min(height + HEAD - BOX.height, value));
          },
        },
      });
      const rect = (element: HTMLElement, box: () => DOMRect) =>
        vi.spyOn(element, 'getBoundingClientRect').mockImplementation(box);
      rect(scroller, () => new DOMRect(BOX.left, BOX.top, BOX.width, BOX.height));
      const top = () => BOX.top + HEAD - scrolled;
      rect(body, () => new DOMRect(0, top(), BOX.width, height));
      columns.forEach((column, index) =>
        rect(column, () => new DOMRect(80 + index * 200, top(), 200, height)),
      );
      for (const element of root().querySelectorAll<HTMLElement>('button')) {
        const start = parseFloat(element.parentElement!.style.insetBlockStart);
        rect(element, () => new DOMRect(80, top() + start, 200, 60));
      }
      vi.spyOn(
        root().querySelector<HTMLElement>('.time-grid__head')!,
        'offsetHeight',
        'get',
      ).mockReturnValue(HEAD);
      vi.spyOn(
        root().querySelector<HTMLElement>('.time-grid__corner')!,
        'offsetWidth',
        'get',
      ).mockReturnValue(80);
    }

    async function wait(ms: number): Promise<void> {
      await vi.advanceTimersByTimeAsync(ms);
    }

    function mouse(type: string, x: number, y: number, on: EventTarget = document): void {
      const init = {
        bubbles: true,
        cancelable: true,
        clientX: x,
        clientY: y,
        button: 0,
        buttons: 1,
        // Zero is a click made by a screen reader, which the CDK does not drag.
        detail: 1,
      };
      if (type === 'mousedown') {
        on.dispatchEvent(new PointerEvent('pointerdown', { ...init, pointerType: 'mouse' }));
      }
      on.dispatchEvent(new MouseEvent(type, init));
    }

    function finger(type: string, x: number, y: number, on: EventTarget): Event {
      if (type === 'touchstart') {
        on.dispatchEvent(
          new PointerEvent('pointerdown', {
            bubbles: true,
            clientX: x,
            clientY: y,
            pointerType: 'touch',
          }),
        );
      }
      const event = new Event(type, { bubbles: true, cancelable: true });
      const point = { identifier: 1, clientX: x, clientY: y, pageX: x, pageY: y, radiusX: 5 };
      const touches = type === 'touchend' ? [] : [point];
      Object.assign(event, { touches, targetTouches: touches, changedTouches: [point] });
      on.dispatchEvent(event);
      return event;
    }

    it('moves the item to the time and the column where it is let go', async () => {
      await showWithLayout();
      // Item 1 begins at 260 px: it is picked up 20 px below.
      mouse('mousedown', 100, 280, button('1'));
      mouse('mousemove', 110, 290);
      mouse('mousemove', 300, 343);
      await wait(20);

      // 63 px lower is 31 minutes: to the closest five, 09:30.
      expect(target()?.textContent).toContain('09:30');
      expect(target()?.closest('ul')).toBe(root().querySelectorAll('ul')[1]);
      mouse('mouseup', 300, 343);

      expect(moves).toEqual([
        { id: '1', columnId: 'b', start: madrid('09:30'), end: madrid('10:00') },
      ]);
      expect(said.at(-1)).toBe('Elemento 1, a las 09:30, Columna Dos');
    });

    it('does not open the item with the click that follows, but does with the next one', async () => {
      await showWithLayout();
      mouse('mousedown', 100, 280, button('1'));
      mouse('mousemove', 110, 290);
      mouse('mousemove', 110, 340);
      mouse('mouseup', 110, 340);
      button('1').click();
      expect(opened).toEqual([]);

      await wait(10);
      button('1').click();
      expect(opened).toEqual(['1']);
    });

    it('leaves the item where it was with Escape', async () => {
      await showWithLayout();
      mouse('mousedown', 100, 280, button('1'));
      mouse('mousemove', 110, 290);
      mouse('mousemove', 300, 343);
      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
      mouse('mousemove', 310, 350);
      mouse('mouseup', 310, 350);

      expect(moves).toEqual([]);
      expect(said.at(-1)).toContain('Movimiento cancelado');
    });

    it('scrolls near the edge, and lands at the time on screen', async () => {
      await showWithLayout();
      mouse('mousedown', 100, 280, button('1'));
      mouse('mousemove', 110, 300);
      await wait(100);
      expect(scroller.scrollTop).toBe(0);

      mouse('mousemove', 110, 495);
      await wait(500);
      const halfway = scroller.scrollTop;
      expect(halfway).toBeGreaterThan(200);
      await wait(5_000);
      // To the very end, and no further.
      expect(scroller.scrollTop).toBe(1440 + HEAD - BOX.height);

      // The pointer has not moved since: 495 - 20 is 1415 px below 08:00, past the last place.
      expect(target()?.textContent).toContain('19:30');
      mouse('mousemove', 110, 300);
      await wait(20);
      // 300 - 20 = 280, and the grid now begins at -940: 1220 px are 610 minutes, 18:10.
      mouse('mouseup', 110, 300);
      expect(moves[0].start).toEqual(madrid('18:10'));
    });

    it('scrolls back up, and stops when the item is let go', async () => {
      await showWithLayout();
      scroller.scrollTop = 600;
      mouse('mousedown', 100, 300, button('2'));
      mouse('mousemove', 110, 320);
      mouse('mousemove', 110, 145);
      await wait(200);
      const scrolled = scroller.scrollTop;
      expect(scrolled).toBeLessThan(600);
      mouse('mouseup', 110, 145);
      await wait(200);

      expect(scroller.scrollTop).toBe(scrolled);
    });

    it('does not move a fixed item', async () => {
      await showWithLayout({ items: [{ ...ITEMS[0], fixed: true }] });
      mouse('mousedown', 100, 280, button('1'));
      mouse('mousemove', 110, 290);
      mouse('mousemove', 300, 343);
      mouse('mouseup', 300, 343);

      expect(moves).toEqual([]);
    });

    it('lets a finger that moves at once scroll, without moving the item', async () => {
      await showWithLayout();
      finger('touchstart', 100, 280, button('1'));
      await wait(50);
      const first = finger('touchmove', 100, 260, button('1'));
      await wait(500);
      const later = finger('touchmove', 100, 200, button('1'));
      finger('touchend', 100, 200, button('1'));

      expect(first.defaultPrevented).toBe(false);
      expect(later.defaultPrevented).toBe(false);
      expect(button('1').classList).not.toContain('time-grid__item--held');
      expect(moves).toEqual([]);
    });

    it('picks an item up with a finger that rests on it, and stops the scroll from its first move', async () => {
      await showWithLayout();
      finger('touchstart', 100, 280, button('1'));
      await wait(400);
      expect(button('1').classList).toContain('time-grid__item--held');

      // Too short for the CDK to start, but the browser must not scroll.
      expect(finger('touchmove', 100, 282, button('1')).defaultPrevented).toBe(true);
      finger('touchmove', 110, 290, button('1'));
      finger('touchmove', 300, 340, button('1'));
      await wait(20);
      finger('touchend', 300, 340, button('1'));
      await wait(20);

      expect(moves).toEqual([
        { id: '1', columnId: 'b', start: madrid('09:30'), end: madrid('10:00') },
      ]);
      expect(button('1').classList).not.toContain('time-grid__item--held');
    });

    it('does not open the menu of the browser under a resting finger, but does with the mouse', async () => {
      await showWithLayout();
      const menu = () => {
        const event = new MouseEvent('contextmenu', { bubbles: true, cancelable: true });
        button('1').dispatchEvent(event);
        return event.defaultPrevented;
      };
      expect(menu()).toBe(false);
      finger('touchstart', 100, 280, button('1'));
      expect(menu()).toBe(true);
      finger('touchend', 100, 280, button('1'));
    });
  });
});
