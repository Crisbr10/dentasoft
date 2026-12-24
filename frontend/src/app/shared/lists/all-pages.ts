import { PageMetadata } from '../../api/models/page-metadata';

/** The most the backend sends in one page (PageLimits). */
export const MAX_PAGE_SIZE = 100;

/**
 * Every item of a paged list, for the screens that show it whole. An item that moves to a later
 * page between two requests comes twice: it is kept once, as it came last.
 */
export async function allPages<T extends { id?: string }>(
  read: (pageable: { page: number; size: number }) => Promise<{
    content: readonly T[];
    page: PageMetadata;
  }>,
): Promise<T[]> {
  const items = new Map<string | undefined, T>();
  for (let page = 0; ; page++) {
    const result = await read({ page, size: MAX_PAGE_SIZE });
    for (const item of result.content) {
      items.set(item.id, item);
    }
    if (page + 1 >= result.page.totalPages) {
      return [...items.values()];
    }
  }
}
