import { inLanes } from './lanes';

const layout = (...spans: [number, number][]) =>
  inLanes(spans.map(([from, to]) => ({ from, to }))).map(
    ({ value, lane, lanes }) => `${value.from}-${value.to}:${lane}/${lanes}`,
  );

describe('inLanes', () => {
  it('gives all the width to what does not overlap, also when one begins as another ends', () => {
    expect(layout([60, 90], [0, 60])).toEqual(['0-60:0/1', '60-90:0/1']);
  });

  it('puts side by side what overlaps, and reuses a lane once it is free', () => {
    expect(layout([0, 60], [30, 90], [60, 120])).toEqual(['0-60:0/2', '30-90:1/2', '60-120:0/2']);
  });

  it('puts side by side what is at the same time', () => {
    expect(layout([0, 30], [0, 30], [0, 30])).toEqual(['0-30:0/3', '0-30:1/3', '0-30:2/3']);
  });

  it('keeps apart the groups that do not touch', () => {
    expect(layout([0, 60], [10, 20], [100, 130])).toEqual(['0-60:0/2', '10-20:1/2', '100-130:0/1']);
  });

  it('is empty without spans', () => {
    expect(layout()).toEqual([]);
  });
});
