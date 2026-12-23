/** Where something is in a column of the grid, in minutes of the axis. */
export interface Span {
  readonly from: number;
  readonly to: number;
}

/** A side-by-side place: `lane` of `lanes`, from zero. */
export interface Laned<T> {
  readonly value: T;
  readonly lane: number;
  readonly lanes: number;
}

/**
 * Puts the spans that overlap side by side, in order of time. Each group of spans that overlap,
 * directly or through another one, shares the width; the rest take all of it.
 */
export function inLanes<T extends Span>(spans: readonly T[]): Laned<T>[] {
  const placed: Laned<T>[] = [];
  let group: { value: T; lane: number }[] = [];
  let groupEnd = -Infinity;

  const close = () => {
    const lanes = Math.max(0, ...group.map(({ lane }) => lane + 1));
    placed.push(...group.map((entry) => ({ ...entry, lanes })));
    group = [];
    groupEnd = -Infinity;
  };

  for (const value of [...spans].sort((a, b) => a.from - b.from || a.to - b.to)) {
    if (value.from >= groupEnd) {
      close();
    }
    const busy = new Set(
      group.filter((other) => other.value.to > value.from).map(({ lane }) => lane),
    );
    let lane = 0;
    while (busy.has(lane)) {
      lane++;
    }
    group.push({ value, lane });
    groupEnd = Math.max(groupEnd, value.to);
  }
  close();
  return placed;
}
