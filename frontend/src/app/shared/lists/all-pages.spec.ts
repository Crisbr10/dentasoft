import { MAX_PAGE_SIZE, allPages } from './all-pages';

function source(pages: { id: string; value?: number }[][]) {
  return vi.fn(({ page }: { page: number; size: number }) =>
    Promise.resolve({
      content: pages[page] ?? [],
      page: { number: page, size: MAX_PAGE_SIZE, totalElements: 0, totalPages: pages.length },
    }),
  );
}

describe('allPages', () => {
  it('reads every page, with the largest size the backend accepts', async () => {
    const read = source([[{ id: 'a' }], [{ id: 'b' }], [{ id: 'c' }]]);

    expect(await allPages(read)).toEqual([{ id: 'a' }, { id: 'b' }, { id: 'c' }]);
    expect(read.mock.calls.map(([pageable]) => pageable)).toEqual([
      { page: 0, size: 100 },
      { page: 1, size: 100 },
      { page: 2, size: 100 },
    ]);
  });

  it('asks once when there is nothing', async () => {
    const read = source([]);

    expect(await allPages(read)).toEqual([]);
    expect(read).toHaveBeenCalledTimes(1);
  });

  it('keeps once an item that moved to a later page between two requests', async () => {
    const read = source([[{ id: 'a', value: 1 }, { id: 'b' }], [{ id: 'a', value: 2 }]]);

    expect(await allPages(read)).toEqual([{ id: 'a', value: 2 }, { id: 'b' }]);
  });
});
