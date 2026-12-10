import { TestBed } from '@angular/core/testing';

import { SIDEBAR_COLLAPSED_KEY, SidebarState } from './sidebar-state';

describe('SidebarState', () => {
  afterEach(() => {
    localStorage.clear();
    vi.restoreAllMocks();
  });

  it('starts expanded when nothing was chosen', () => {
    expect(TestBed.inject(SidebarState).collapsed()).toBe(false);
  });

  it('remembers the choice on this device, as a plain flag and nothing else', () => {
    const state = TestBed.inject(SidebarState);

    state.toggle();

    expect(state.collapsed()).toBe(true);
    expect(localStorage.getItem(SIDEBAR_COLLAPSED_KEY)).toBe('true');
    state.toggle();
    expect(state.collapsed()).toBe(false);
    expect(localStorage.getItem(SIDEBAR_COLLAPSED_KEY)).toBe('false');
    expect(localStorage.length).toBe(1);
  });

  it('starts collapsed when it was left collapsed', () => {
    localStorage.setItem(SIDEBAR_COLLAPSED_KEY, 'true');

    expect(TestBed.inject(SidebarState).collapsed()).toBe(true);
  });

  it('works without storage (a browser that refuses it): the choice lasts until the page is left', () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('storage refused');
    });
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('storage refused');
    });
    const state = TestBed.inject(SidebarState);

    expect(state.collapsed()).toBe(false);
    state.toggle();

    expect(state.collapsed()).toBe(true);
  });
});
